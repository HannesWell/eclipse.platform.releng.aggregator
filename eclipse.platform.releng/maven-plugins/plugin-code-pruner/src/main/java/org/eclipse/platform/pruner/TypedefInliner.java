/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.FileASTRequestor;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.Javadoc;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.MalformedTreeException;

final class TypedefInliner {
	record Change(String original, String replacement) {}

	record Plan(Map<Path, Change> changes, List<String> renames, Charset encoding) {
		void apply() throws IOException {
			for (var entry : changes.entrySet()) {
				if (!Files.readString(entry.getKey(), encoding).equals(entry.getValue().original())) {
					throw new IOException("Source changed since analysis: " + entry.getKey());
				}
			}
			for (var entry : changes.entrySet()) {
				if (entry.getValue().replacement() != null) {
					Files.writeString(entry.getKey(), entry.getValue().replacement(), encoding);
				}
			}
			for (var entry : changes.entrySet()) {
				if (entry.getValue().replacement() == null) {
					Files.delete(entry.getKey());
				}
			}
		}
	}

	private record TypeSource(Path file, TypeDeclaration declaration) {}
	private record Alias(TypeSource subclass, TypeSource superclass) {}

	private final ProjectEnvironment environment;
	private final Set<String> requested;
	private final List<Path> roots = new ArrayList<>();
	private final Map<Path, String> sources = new LinkedHashMap<>();
	private final Map<Path, CompilationUnit> units = new LinkedHashMap<>();
	private final Map<String, String> options = new HashMap<>();

	TypedefInliner(ProjectEnvironment environment, List<String> types) {
		this.environment = environment;
		requested = new LinkedHashSet<>(types);
		if (requested.size() != types.size() || requested.stream().anyMatch(name -> name == null || name.isBlank())) {
			throw new IllegalArgumentException("Typedef names must be nonempty and unique.");
		}
		if (!JavaCore.getAllVersions().contains(environment.sourceLevel())) {
			throw new IllegalArgumentException("JDT does not support Java source level " + environment.sourceLevel());
		}
		JavaCore.setComplianceOptions(environment.sourceLevel(), options);
		options.put(JavaCore.COMPILER_DOC_COMMENT_SUPPORT, JavaCore.ENABLED);
	}

	Plan plan() throws IOException {
		readSources();
		parse(roots, sources.keySet().stream().toList(), units::put);
		Map<String, TypeSource> types = new LinkedHashMap<>();
		for (var entry : units.entrySet()) {
			for (Object item : entry.getValue().types()) {
				if (item instanceof TypeDeclaration type && type.resolveBinding() != null) {
					types.put(type.resolveBinding().getTypeDeclaration().getKey(), new TypeSource(entry.getKey(), type));
				}
			}
		}
		Map<String, Alias> aliases = new LinkedHashMap<>();
		Set<Path> participating = new HashSet<>();
		for (String name : requested) {
			TypeSource subclass = types.values().stream()
					.filter(type -> type.declaration().resolveBinding().getQualifiedName().equals(name))
					.findFirst().orElseThrow(() -> new IOException("Typedef subclass not found: " + name));
			ITypeBinding baseBinding = subclass.declaration().resolveBinding().getSuperclass();
			TypeSource superclass = baseBinding == null ? null : types.get(baseBinding.getTypeDeclaration().getKey());
			if (superclass == null) {
				throw new IOException("Superclass must be a source class in this plugin: " + name);
			}
			checkAlias(subclass, superclass);
			if (!participating.add(subclass.file()) || !participating.add(superclass.file())) {
				throw new IOException("Typedefs cannot share or overlap source classes: " + name);
			}
			aliases.put(baseBinding.getTypeDeclaration().getKey(), new Alias(subclass, superclass));
		}

		Map<Path, String> rewritten = new LinkedHashMap<>();
		for (var entry : units.entrySet()) {
			CompilationUnit unit = entry.getValue();
			ASTRewrite rewrite = ASTRewrite.create(unit.getAST());
			boolean[] changed = new boolean[1];
			unit.accept(new ASTVisitor(true) {
				@Override
				public boolean visit(Javadoc node) {
					return aliases.values().stream().noneMatch(alias -> node.getParent() == alias.superclass().declaration());
				}

				@Override
				public boolean visit(SimpleName node) {
					IBinding binding = node.resolveBinding();
					ITypeBinding type = binding instanceof ITypeBinding t ? t
							: binding instanceof IMethodBinding method && method.isConstructor()
									? method.getDeclaringClass() : null;
					if (type != null) {
						Alias alias = aliases.get(type.getTypeDeclaration().getKey());
						if (alias != null && node.getIdentifier().equals(alias.superclass().declaration().getName().getIdentifier())) {
							rewrite.replace(node, unit.getAST().newSimpleName(
									alias.subclass().declaration().getName().getIdentifier()), null);
							changed[0] = true;
						}
					}
					return true;
				}
			});
			for (Alias alias : aliases.values()) {
				if (alias.superclass().file().equals(entry.getKey())) {
					Javadoc doc = alias.subclass().declaration().getJavadoc();
					String text = doc == null ? null : sources.get(alias.subclass().file())
							.substring(doc.getStartPosition(), doc.getStartPosition() + doc.getLength());
					rewrite.set(alias.superclass().declaration(), TypeDeclaration.JAVADOC_PROPERTY,
							text == null ? null : rewrite.createStringPlaceholder(text, ASTNode.JAVADOC), null);
					if (doc != null) {
						copyDocumentationImports(alias, unit, rewrite);
					}
					changed[0] = true;
				}
			}
			if (changed[0]) {
				Document document = new Document(sources.get(entry.getKey()));
				try {
					rewrite.rewriteAST(document, options).apply(document);
				} catch (MalformedTreeException | BadLocationException e) {
					throw new IOException("Cannot rewrite " + entry.getKey(), e);
				}
				rewritten.put(entry.getKey(), document.get());
			}
		}
		Map<Path, Change> changes = new LinkedHashMap<>();
		for (var entry : rewritten.entrySet()) {
			changes.put(entry.getKey(), new Change(sources.get(entry.getKey()), entry.getValue()));
		}
		List<String> renames = new ArrayList<>();
		for (Alias alias : aliases.values()) {
			Path parent = alias.superclass().file();
			Path child = alias.subclass().file();
			changes.put(child, new Change(sources.get(child), rewritten.get(parent)));
			changes.put(parent, new Change(sources.get(parent), null));
			renames.add(alias.superclass().declaration().resolveBinding().getQualifiedName()
					+ " -> " + alias.subclass().declaration().resolveBinding().getQualifiedName());
		}
		validate(changes);
		return new Plan(Map.copyOf(changes), List.copyOf(renames), environment.encoding());
	}

	private void copyDocumentationImports(Alias alias, CompilationUnit destination, ASTRewrite rewrite) {
		Set<String> names = new HashSet<>();
		Set<String> packages = new HashSet<>();
		Set<String> owners = new HashSet<>();
		alias.subclass().declaration().getJavadoc().accept(new ASTVisitor(true) {
			@Override
			public boolean visit(SimpleName name) {
				names.add(name.getIdentifier());
				IBinding binding = name.resolveBinding();
				ITypeBinding type = binding instanceof ITypeBinding t ? t
						: binding instanceof IMethodBinding method ? method.getDeclaringClass()
						: binding instanceof IVariableBinding variable ? variable.getDeclaringClass() : null;
				if (type != null) {
					type = type.getTypeDeclaration();
					owners.add(type.getQualifiedName());
					if (type.getPackage() != null) {
						packages.add(type.getPackage().getName());
					}
				}
				return true;
			}
		});
		Set<String> existing = new HashSet<>();
		for (Object item : destination.imports()) {
			existing.add(item.toString());
		}
		var imports = rewrite.getListRewrite(destination, CompilationUnit.IMPORTS_PROPERTY);
		for (Object item : units.get(alias.subclass().file()).imports()) {
			ImportDeclaration declaration = (ImportDeclaration) item;
			String name = declaration.getName().getFullyQualifiedName();
			boolean used = declaration.isOnDemand()
					? (declaration.isStatic() ? owners : packages).contains(name)
					: names.contains(name.substring(name.lastIndexOf('.') + 1));
			if (used && existing.add(declaration.toString())) {
				imports.insertLast(ASTNode.copySubtree(destination.getAST(), declaration), null);
			}
		}
	}

	private void checkAlias(TypeSource child, TypeSource parent) throws IOException {
		TypeDeclaration sub = child.declaration();
		TypeDeclaration base = parent.declaration();
		String name = sub.resolveBinding().getQualifiedName();
		if (sub.isInterface() || base.isInterface() || sub.getSuperclassType() == null
				|| sub.getSuperclassType().isParameterizedType() || !sub.superInterfaceTypes().isEmpty()
				|| !sub.typeParameters().isEmpty() || !base.typeParameters().isEmpty()
				|| !sub.modifiers().stream().allMatch(item -> item instanceof Modifier)
				|| sub.getModifiers() != base.getModifiers()
				|| !sub.resolveBinding().getPackage().getName().equals(base.resolveBinding().getPackage().getName())
				|| units.get(child.file()).types().size() != 1 || units.get(parent.file()).types().size() != 1
				|| !child.file().getFileName().toString().equals(sub.getName().getIdentifier() + ".java")
				|| !parent.file().getFileName().toString().equals(base.getName().getIdentifier() + ".java")) {
			throw new IOException("Typedef and superclass must be standalone top-level non-generic classes in the "
					+ "same package with matching modifiers; subclass annotations and interfaces are unsupported: " + name);
		}
		for (Object member : sub.bodyDeclarations()) {
			if (!(member instanceof MethodDeclaration constructor) || !constructor.isConstructor()
					|| !constructor.parameters().isEmpty() || !constructor.thrownExceptionTypes().isEmpty()
					|| !constructor.typeParameters().isEmpty()
					|| !constructor.modifiers().stream().allMatch(item -> item instanceof Modifier)
					|| constructor.getBody() == null || !constructor.getBody().statements().isEmpty()) {
				throw new IOException("Typedef subclass contains behavior that cannot be discarded: " + name);
			}
		}
		List<IMethodBinding> childConstructors = Stream.of(sub.resolveBinding().getDeclaredMethods())
				.filter(IMethodBinding::isConstructor).toList();
		List<IMethodBinding> parentConstructors = Stream.of(base.resolveBinding().getDeclaredMethods())
				.filter(IMethodBinding::isConstructor).toList();
		if (childConstructors.size() != 1 || parentConstructors.size() != 1
				|| parentConstructors.getFirst().getParameterTypes().length != 0
				|| childConstructors.getFirst().getModifiers() != parentConstructors.getFirst().getModifiers()
				|| parentConstructors.getFirst().getExceptionTypes().length != 0) {
			throw new IOException("Typedef and superclass must have matching no-argument constructors: " + name);
		}
		if (sub.getJavadoc() != null) {
			boolean[] refersToParent = new boolean[1];
			sub.getJavadoc().accept(new ASTVisitor(true) {
				@Override
				public boolean visit(SimpleName node) {
					if (node.resolveBinding() instanceof ITypeBinding type
							&& type.getTypeDeclaration().isEqualTo(base.resolveBinding().getTypeDeclaration())) {
						refersToParent[0] = true;
					}
					return true;
				}
			});
			if (refersToParent[0]) {
				throw new IOException("Typedef documentation refers to its superclass: " + name);
			}
		}
	}

	private void readSources() throws IOException {
		for (Path root : environment.roots()) {
			if (Files.isSymbolicLink(root) || !Files.isDirectory(root)) {
				throw new IOException("Source root must be an existing non-symlink directory: " + root);
			}
			Path real = root.toRealPath();
			if (!roots.contains(real)) {
				roots.add(real);
			}
		}
		for (Path root : roots) {
			if (roots.stream().anyMatch(other -> !other.equals(root) && root.startsWith(other))) {
				throw new IOException("Overlapping source roots are not supported: " + root);
			}
			try (Stream<Path> files = Files.walk(root)) {
				for (Path file : files.sorted().toList()) {
					if (Files.isSymbolicLink(file)) {
						throw new IOException("Symbolic links in source roots are not supported: " + file);
					}
					if (Files.isRegularFile(file) && file.toString().endsWith(".java")) {
						sources.put(file, Files.readString(file, environment.encoding()));
					}
				}
			}
		}
	}

	private void parse(List<Path> sourceRoots, List<Path> files, BiConsumer<Path, CompilationUnit> consumer)
			throws IOException {
		if (files.isEmpty()) {
			return;
		}
		ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
		parser.setResolveBindings(true);
		parser.setCompilerOptions(options);
		parser.setEnvironment(environment.classpath().stream().map(Path::toString).toArray(String[]::new),
				sourceRoots.stream().map(Path::toString).toArray(String[]::new),
				sourceRoots.stream().map(_ -> environment.encoding().name()).toArray(String[]::new), true);
		List<String> errors = new ArrayList<>();
		parser.createASTs(files.stream().map(Path::toString).toArray(String[]::new),
				files.stream().map(_ -> environment.encoding().name()).toArray(String[]::new), new String[0],
				new FileASTRequestor() {
					@Override
					public void acceptAST(String sourceFilePath, CompilationUnit unit) {
						for (IProblem problem : unit.getProblems()) {
							if (problem.isError()) {
								errors.add(sourceFilePath + ":" + problem.getSourceLineNumber() + ": " + problem.getMessage());
							}
						}
						consumer.accept(Path.of(sourceFilePath), unit);
					}
				}, null);
		if (!errors.isEmpty()) {
			throw new IOException("Source analysis failed; no sources were modified:\n" + String.join("\n", errors));
		}
	}

	private void validate(Map<Path, Change> changes) throws IOException {
		Path temporary = Files.createTempDirectory("typedef-inliner-");
		try {
			List<Path> stagedRoots = new ArrayList<>();
			List<Path> stagedFiles = new ArrayList<>();
			for (int i = 0; i < roots.size(); i++) {
				Path root = roots.get(i);
				Path staged = Files.createDirectory(temporary.resolve(Integer.toString(i)));
				stagedRoots.add(staged);
				for (var source : sources.entrySet()) {
					if (source.getKey().startsWith(root)) {
						Change change = changes.get(source.getKey());
						String text = change == null ? source.getValue() : change.replacement();
						if (text != null) {
							Path file = staged.resolve(root.relativize(source.getKey()));
							Files.createDirectories(file.getParent());
							Files.writeString(file, text, environment.encoding());
							stagedFiles.add(file);
						}
					}
				}
			}
			parse(stagedRoots, stagedFiles, (_, _) -> {});
		} finally {
			try (Stream<Path> files = Files.walk(temporary)) {
				for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(file);
				}
			}
		}
	}
}
