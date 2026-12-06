/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.SequencedSet;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.Annotation;
import org.eclipse.jdt.core.dom.AnnotationTypeMemberDeclaration;
import org.eclipse.jdt.core.dom.ArrayCreation;
import org.eclipse.jdt.core.dom.ArrayInitializer;
import org.eclipse.jdt.core.dom.BooleanLiteral;
import org.eclipse.jdt.core.dom.CharacterLiteral;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.EnumConstantDeclaration;
import org.eclipse.jdt.core.dom.EnumDeclaration;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.Javadoc;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.NullLiteral;
import org.eclipse.jdt.core.dom.NumberLiteral;
import org.eclipse.jdt.core.dom.RecordDeclaration;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.StringLiteral;
import org.eclipse.jdt.core.dom.TextBlock;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.MalformedTreeException;

final class SourcePruner {
	record Change(String original, String replacement) {
	}

	record Plan(Map<Path, Change> changes, List<String> removedDeclarations, Charset encoding) {
		void apply() throws IOException {
			// Check the entire plan before writing, not just each individual file.
			for (Entry<Path, Change> entry : changes.entrySet()) {
				if (!Files.readString(entry.getKey(), encoding).equals(entry.getValue().original())) {
					throw new IOException("Source changed since analysis: " + entry.getKey());
				}
			}
			for (Entry<Path, Change> entry : changes.entrySet()) {
				if (entry.getValue().replacement() == null) {
					Files.delete(entry.getKey());
				} else {
					Files.writeString(entry.getKey(), entry.getValue().replacement(), encoding);
				}
			}
		}
	}

	private static final class Declaration {
		final ASTNode node;
		final String identifier;
		final String qualifiedName;
		final Path file;
		final Set<Declaration> dependencies = new LinkedHashSet<>();

		Declaration(ASTNode node, String identifier, String qualifiedName, Path file) {
			this.node = node;
			this.identifier = identifier;
			this.qualifiedName = qualifiedName;
			this.file = file;
		}

		String name() {
			if (node instanceof MethodDeclaration method) {
				return qualifiedName + "(" + String.join(", ",
						method.parameters().stream().map(Object::toString).toList()) + ")";
			}
			return qualifiedName;
		}
	}

	private final SequencedSet<Path> roots = new LinkedHashSet<>();
	private final Path target;
	private final Charset encoding;
	private final Map<String, String> options;
	private final Set<String> keepTypes;
	private final boolean preserveFieldInitializers;
	private final Map<Path, String> sources = new LinkedHashMap<>();
	private final Map<Path, CompilationUnit> units = new LinkedHashMap<>();
	private final Map<ASTNode, Declaration> declarations = new IdentityHashMap<>();
	private final Map<String, List<Declaration>> names = new LinkedHashMap<>();
	private final List<Declaration> orderedDeclarations = new ArrayList<>();

	SourcePruner(List<Path> roots, Path target, Charset encoding, String sourceLevel,
			List<String> keepTypes, boolean preserveFieldInitializers) throws IOException {
		for (Path root : roots) {
			if (Files.isSymbolicLink(root)) {
				throw new IOException("Symbolic source roots are not supported: " + root);
			}
			if (!Files.isDirectory(root)) {
				throw new IOException("Source root does not exist: " + root);
			}
			Path real = root.toRealPath();
			if (!this.roots.contains(real)) {
				this.roots.add(real);
			}
		}
		for (Path root : this.roots) {
			if (this.roots.stream().anyMatch(other -> !other.equals(root) && root.startsWith(other))) {
				throw new IOException("Overlapping source roots are not supported: " + root);
			}
		}
		this.target = target.toRealPath();
		if (this.roots.stream().noneMatch(this.target::startsWith)) {
			throw new IOException("Selected folder is not within a Tycho source root: " + target);
		}
		this.encoding = encoding;
		this.keepTypes = Set.copyOf(keepTypes);
		this.preserveFieldInitializers = preserveFieldInitializers;
		options = new HashMap<>();
		if (!JavaCore.getAllVersions().contains(sourceLevel)) {
			throw new IllegalArgumentException("JDT does not support Java source level " + sourceLevel
					+ "; configure clean.sourceLevel explicitly.");
		}
		JavaCore.setComplianceOptions(sourceLevel, options);
		options.put(JavaCore.COMPILER_DOC_COMMENT_SUPPORT, JavaCore.DISABLED);
	}

	Plan plan() throws IOException {
		for (Path root : roots) {
			try (Stream<Path> files = Files.walk(root)) {
				for (Path file : files.sorted().toList()) {
					if (Files.isSymbolicLink(file)) {
						throw new IOException("Symbolic links in source roots are not supported: " + file);
					}
					if (Files.isRegularFile(file) && file.toString().endsWith(".java")) {
						sources.put(file, Files.readString(file, encoding));
					}
				}
			}
		}
		for (Entry<Path, String> source : sources.entrySet()) {
			units.put(source.getKey(), parse(source.getKey(), source.getValue()));
		}
		indexDeclarations();
		Set<Declaration> live = reachableDeclarations();
		Map<Path, Change> changes = new LinkedHashMap<>();
		List<String> removed = new ArrayList<>();
		units.forEach((file, unit) -> {
			if (!file.startsWith(target)) {
				return;
			}
			ASTRewrite rewrite = ASTRewrite.create(unit.getAST());
			Set<ASTNode> dead = Collections.newSetFromMap(new IdentityHashMap<>());
			declarations.values().stream().filter(d -> d.file.equals(file) && !live.contains(d))
			.forEach(d -> dead.add(d.node));
			for (Declaration declaration : orderedDeclarations) {
				if (dead.contains(declaration.node)) {
					removed.add(declaration.name());
					if (!hasDeadAncestor(declaration.node, dead)) {
						remove(rewrite, declaration.node, dead);
					}
				}
			}
			boolean removedImport = false;
			for (Object value : unit.imports()) {
				ImportDeclaration imported = (ImportDeclaration) value;
				String importedName = imported.getName().getFullyQualifiedName();
				List<Declaration> candidates = imported.isOnDemand() ? List.of()
						: find(importedName.substring(importedName.lastIndexOf('.') + 1));
				if (!candidates.isEmpty() && candidates.stream().noneMatch(live::contains)) {
					rewrite.remove(imported, null);
					removedImport = true;
				}
			}
			if (dead.isEmpty() && !removedImport) {
				return;
			}
			boolean hasTypes = unit.types().stream().anyMatch(type -> !dead.contains(type));
			String replacement = null;
			if (hasTypes || unit.types().isEmpty()) {
				Document document = new Document(sources.get(file));
				try {
					rewrite.rewriteAST(document, options).apply(document);
				} catch (MalformedTreeException | BadLocationException e) {
					throw new IllegalStateException("Cannot rewrite " + file, e);
				}
				replacement = document.get();
			}
			changes.put(file, new Change(sources.get(file), replacement));
		});
		validate(changes);
		return new Plan(Collections.unmodifiableMap(changes), removed.stream().sorted().toList(), encoding);
	}

	private CompilationUnit parse(Path file, String source) throws IOException {
		ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
		parser.setKind(ASTParser.K_COMPILATION_UNIT);
		parser.setResolveBindings(false);
		parser.setStatementsRecovery(false);
		parser.setCompilerOptions(options);
		parser.setSource(source.toCharArray());
		CompilationUnit unit = (CompilationUnit) parser.createAST(null);
		List<String> errors = new ArrayList<>();
		for (IProblem problem : unit.getProblems()) {
			if (problem.isError()) {
				errors.add(file + ":" + problem.getSourceLineNumber() + ": " + problem.getMessage());
			}
		}
		if (!errors.isEmpty()) {
			throw new IOException("Source analysis failed; no sources were modified:\n" + String.join("\n", errors));
		}
		return unit;
	}

	private void indexDeclarations() throws IOException {
		units.forEach((path, unit) -> {
			unit.accept(new ASTVisitor() {
				@Override
				public boolean preVisit2(ASTNode node) {
					if (node instanceof AbstractTypeDeclaration type && isMember(type)) {
						add(type, type.getName(), path);
					} else if (node instanceof MethodDeclaration method && isMember(method)) {
						add(method, method.getName(), path);
					} else if (node instanceof AnnotationTypeMemberDeclaration member) {
						add(member, member.getName(), path);
					} else if (node instanceof VariableDeclarationFragment field
							&& field.getParent() instanceof FieldDeclaration && isMember(field.getParent())) {
						add(field, field.getName(), path);
					} else if (node instanceof EnumConstantDeclaration constant) {
						add(constant, constant.getName(), path);
					}
					return true;
				}
			});

		});
		Set<String> found = new HashSet<>();
		for (Declaration declaration : orderedDeclarations) {
			if (declaration.node instanceof AbstractTypeDeclaration) {
				found.add(declaration.qualifiedName);
			}
		}
		if (!found.containsAll(keepTypes)) {
			Set<String> missing = new LinkedHashSet<>(keepTypes);
			missing.removeAll(found);
			throw new IOException("keepTypes did not match plugin types: " + missing);
		}
	}

	private static boolean isMember(ASTNode node) {
		if (node.getParent() instanceof CompilationUnit) {
			return true;
		}
		return node.getParent() instanceof AbstractTypeDeclaration && isMember(node.getParent());
	}

	private void add(ASTNode node, SimpleName name, Path file) {
		Declaration owner = owner(node);
		String prefix;
		if (owner != null) {
			prefix = owner.qualifiedName + (node instanceof AbstractTypeDeclaration ? "." : "#");
		} else {
			var packageDeclaration = units.get(file).getPackage();
			prefix = packageDeclaration == null ? "" : packageDeclaration.getName().getFullyQualifiedName() + ".";
		}
		Declaration declaration = new Declaration(node, name.getIdentifier(), prefix + name.getIdentifier(), file);
		declarations.put(node, declaration);
		orderedDeclarations.add(declaration);
		names.computeIfAbsent(declaration.identifier, _ -> new ArrayList<>()).add(declaration);
	}

	private Set<Declaration> reachableDeclarations() {
		Set<Declaration> seeds = new LinkedHashSet<>();
		for (Declaration declaration : orderedDeclarations) {
			declaration.dependencies.addAll(find(declaration.identifier));
			Declaration owner = owner(declaration.node);
			if (owner != null) {
				declaration.dependencies.add(owner);
			}
			scan(declaration, declaration.node);
			if (declaration.node instanceof VariableDeclarationFragment field) {
				FieldDeclaration parent = (FieldDeclaration) field.getParent();
				scan(declaration, parent.getType());
				for (Object modifier : parent.modifiers()) {
					scan(declaration, (ASTNode) modifier);
				}
				if (preserveFieldInitializers && field.getInitializer() != null && owner != null
						&& !isEffectFreeInitializer(field.getInitializer())) {
					owner.dependencies.add(declaration);
				}
			}
			if (owner != null && (declaration.node instanceof EnumConstantDeclaration
					|| declaration.node instanceof AnnotationTypeMemberDeclaration)) {
				owner.dependencies.add(declaration);
			}
			if (declaration.node instanceof MethodDeclaration method && owner != null) {
				if (method.isConstructor() || Modifier.isAbstract(method.getModifiers())
						|| preservesDispatchContract(method, owner)) {
					owner.dependencies.add(declaration);
				}
			}
			if (!declaration.file.startsWith(target) || isKept(declaration)) {
				seeds.add(declaration);
			}
		}
		// package-info annotations are executable metadata even though they do not
		// declare a type.
		for (CompilationUnit unit : units.values()) {
			if (unit.types().isEmpty()) {
				unit.accept(new ASTVisitor() {
					@Override
					public boolean visit(SimpleName name) {
						seeds.addAll(find(name.getIdentifier()));
						return true;
					}
				});
			}
		}
		units.forEach((path, unit) -> {
			if (!path.startsWith(target)) {
				for (Object value : unit.imports()) {
					((ImportDeclaration) value).accept(new ASTVisitor() {
						@Override
						public boolean visit(SimpleName name) {
							seeds.addAll(find(name.getIdentifier()));
							return true;
						}
					});
				}
			}
		});
		Set<Declaration> live = new LinkedHashSet<>();
		ArrayDeque<Declaration> queue = new ArrayDeque<>(seeds);
		while (!queue.isEmpty()) {
			Declaration next = queue.removeFirst();
			if (live.add(next)) {
				queue.addAll(next.dependencies);
			}
		}
		return live;
	}

	private static boolean isEffectFreeInitializer(Expression expression) {
		if (expression instanceof NullLiteral
				|| expression instanceof BooleanLiteral || expression instanceof CharacterLiteral
				|| expression instanceof NumberLiteral || expression instanceof StringLiteral
				|| expression instanceof TextBlock) {
			return true;
		}
		if (expression instanceof ArrayInitializer initializer) {
			return initializer.expressions().stream()
					.allMatch(element -> isEffectFreeInitializer((Expression) element));
		}
		if (expression instanceof ArrayCreation creation && creation.getInitializer() != null) {
			return isEffectFreeInitializer(creation.getInitializer());
		}
		return false;
	}

	private boolean isKept(Declaration declaration) {
		for (Declaration current = declaration; current != null; current = owner(current.node)) {
			if (current.node instanceof AbstractTypeDeclaration && keepTypes.contains(current.qualifiedName)) {
				return true;
			}
		}
		return false;
	}

	private Declaration owner(ASTNode node) {
		for (ASTNode parent = node.getParent(); parent != null; parent = parent.getParent()) {
			Declaration declaration = declarations.get(parent);
			if (declaration != null) {
				return declaration;
			}
		}
		return null;
	}

	private void scan(Declaration declaration, ASTNode subtree) {
		subtree.accept(new ASTVisitor() {
			@Override
			public boolean preVisit2(ASTNode node) {
				return node == declaration.node || (!declarations.containsKey(node)
						&& (!(node instanceof FieldDeclaration) || !isMember(node)));
			}

			@Override
			public boolean visit(Javadoc node) {
				return false;
			}

			@Override
			public boolean visit(SimpleName node) {
				if (!node.isDeclaration()) {
					declaration.dependencies.addAll(find(node.getIdentifier()));
				}
				return true;
			}
		});
	}

	private static boolean preservesDispatchContract(MethodDeclaration method, Declaration owner) {
		if (Modifier.isPrivate(method.getModifiers()) || Modifier.isStatic(method.getModifiers())) {
			return false;
		}
		if (Set.of("equals", "hashCode", "toString", "clone", "finalize").contains(method.getName().getIdentifier())) {
			return true;
		}
		if (method.modifiers().stream().anyMatch(modifier -> modifier instanceof Annotation annotation
				&& (annotation.getTypeName().getFullyQualifiedName().equals("Override")
						|| annotation.getTypeName().getFullyQualifiedName().equals("java.lang.Override")))) {
			return true;
		}
		if (owner.node instanceof TypeDeclaration type) {
			return type.getSuperclassType() != null || !type.superInterfaceTypes().isEmpty();
		}
		if (owner.node instanceof EnumDeclaration type) {
			return !type.superInterfaceTypes().isEmpty();
		}
		if (owner.node instanceof RecordDeclaration type) {
			return !type.superInterfaceTypes().isEmpty();
		}
		return false;
	}

	private List<Declaration> find(String identifier) {
		return names.getOrDefault(identifier, List.of());
	}

	private static boolean hasDeadAncestor(ASTNode node, Set<ASTNode> dead) {
		for (ASTNode parent = node.getParent(); parent != null; parent = parent.getParent()) {
			if (dead.contains(parent)) {
				return true;
			}
		}
		return false;
	}

	private static void remove(ASTRewrite rewrite, ASTNode node, Set<ASTNode> dead) {
		if (node instanceof VariableDeclarationFragment && node.getParent() instanceof FieldDeclaration field) {
			if (field.fragments().stream().allMatch(dead::contains)) {
				if (node == field.fragments().get(0)) {
					rewrite.remove(field, null);
				}
			} else {
				rewrite.remove(node, null);
			}
		} else {
			rewrite.remove(node, null);
		}
	}

	private void validate(Map<Path, Change> changes) throws IOException {
		for (Entry<Path, Change> entry : changes.entrySet()) {
			if (entry.getValue().replacement() != null) {
				parse(entry.getKey(), entry.getValue().replacement());
			}
		}
	}
}
