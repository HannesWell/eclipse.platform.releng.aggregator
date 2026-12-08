/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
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
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;

final class TypedefInliner {
	record Result(List<String> renames, Set<Path> changedFiles) {
	}

	private record TypeSource(Path file, TypeDeclaration declaration) {
	}

	private record Alias(TypeSource subclass, TypeSource superclass) {
	}

	private final JavaSources javaSources;
	private final Set<String> requested;
	private final Map<Path, CompilationUnit> units = new LinkedHashMap<>();

	TypedefInliner(ProjectEnvironment environment, List<String> types) throws IOException {
		requested = new LinkedHashSet<>(types);
		if (requested.size() != types.size() || requested.stream().anyMatch(name -> name == null || name.isBlank())) {
			throw new IllegalArgumentException("Typedef names must be nonempty and unique.");
		}
		javaSources = new JavaSources(environment, true);
	}

	Result inline() throws IOException {
		units.putAll(javaSources.parse());
		Map<String, TypeSource> types = new LinkedHashMap<>();
		units.forEach((file, unit) -> {
			for (Object item : unit.types()) {
				if (item instanceof TypeDeclaration type && type.resolveBinding() != null) {
					types.put(type.resolveBinding().getQualifiedName(), new TypeSource(file, type));
				}
			}
		});
		Map<String, Alias> aliases = new LinkedHashMap<>();
		List<String> renames = new ArrayList<>();
		Set<Path> participating = new HashSet<>();
		for (String name : requested) {
			TypeSource subclass = types.get(name);
			if (subclass == null) {
				throw new IOException("Typedef subclass not found: " + name);
			}
			ITypeBinding baseBinding = subclass.declaration().resolveBinding().getSuperclass();
			TypeSource superclass = baseBinding == null ? null
					: types.get(baseBinding.getTypeDeclaration().getQualifiedName());
			if (superclass == null) {
				throw new IOException("Superclass must be a source class in this plugin: " + name);
			}
			checkAlias(subclass, superclass);
			if (!participating.add(subclass.file()) || !participating.add(superclass.file())) {
				throw new IOException("Typedefs cannot share or overlap source classes: " + name);
			}
			aliases.put(baseBinding.getTypeDeclaration().getKey(), new Alias(subclass, superclass));
			renames.add(baseBinding.getQualifiedName() + " -> " + name);
		}

		Map<Path, String> changes = new LinkedHashMap<>();
		for (var entry : units.entrySet()) {
			Path file = entry.getKey();
			if (aliases.values().stream().anyMatch(alias -> alias.subclass().file().equals(file))) {
				continue;
			}
			CompilationUnit unit = entry.getValue();
			ASTRewrite rewrite = ASTRewrite.create(unit.getAST());
			boolean[] changed = { false };
			Alias ownAlias = aliases.values().stream()
					.filter(alias -> alias.superclass().file().equals(file)).findFirst().orElse(null);
			unit.accept(new ASTVisitor(true) {
				@Override
				public boolean visit(Javadoc node) {
					return ownAlias == null || node.getParent() != ownAlias.superclass().declaration();
				}

				@Override
				public boolean visit(SimpleName node) {
					String replacement = replacement(node, aliases);
					if (replacement != null) {
						rewrite.replace(node, unit.getAST().newSimpleName(replacement), null);
						changed[0] = true;
					}
					return true;
				}
			});
			if (ownAlias != null) {
				TypeSource subclass = ownAlias.subclass();
				TypeDeclaration base = ownAlias.superclass().declaration();
				Javadoc doc = subclass.declaration().getJavadoc();
				String text = doc == null ? null : rewriteText(subclass.file(), doc, aliases);
				rewrite.set(base, TypeDeclaration.JAVADOC_PROPERTY,
						text == null ? null : rewrite.createStringPlaceholder(text, ASTNode.JAVADOC), null);
				if (doc != null) {
					copyDocumentationImports(subclass, file, unit, rewrite, aliases);
				}
				changes.put(subclass.file(), javaSources.rewrite(file, rewrite));
				changes.put(file, null);
			} else if (changed[0]) {
				changes.put(file, javaSources.rewrite(file, rewrite));
			}
		}
		javaSources.apply(changes);
		return new Result(List.copyOf(renames), Set.copyOf(changes.keySet()));
	}

	private static String replacement(SimpleName node, Map<String, Alias> aliases) {
		IBinding binding = node.resolveBinding();
		ITypeBinding type = binding instanceof ITypeBinding t ? t
				: binding instanceof IMethodBinding method && method.isConstructor() ? method.getDeclaringClass() : null;
		Alias alias = type == null ? null : aliases.get(type.getTypeDeclaration().getKey());
		return alias != null && node.getIdentifier().equals(alias.superclass().declaration().getName().getIdentifier())
				? alias.subclass().declaration().getName().getIdentifier() : null;
	}

	private String rewriteText(Path file, ASTNode root, Map<String, Alias> aliases) {
		List<SimpleName> names = new ArrayList<>();
		root.accept(new ASTVisitor(true) {
			@Override
			public boolean visit(SimpleName node) {
				if (replacement(node, aliases) != null) {
					names.add(node);
				}
				return true;
			}
		});
		StringBuilder text = new StringBuilder(javaSources.sources.get(file)
				.substring(root.getStartPosition(), root.getStartPosition() + root.getLength()));
		names.sort(Comparator.comparingInt(ASTNode::getStartPosition).reversed());
		for (SimpleName name : names) {
			int start = name.getStartPosition() - root.getStartPosition();
			text.replace(start, start + name.getLength(), replacement(name, aliases));
		}
		return text.toString();
	}

	private void copyDocumentationImports(TypeSource subclass, Path destinationFile, CompilationUnit destination,
			ASTRewrite rewrite, Map<String, Alias> aliases) {
		Set<String> names = new HashSet<>();
		Set<String> packages = new HashSet<>();
		Set<String> owners = new HashSet<>();
		subclass.declaration().getJavadoc().accept(new ASTVisitor(true) {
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
			existing.add(rewriteText(destinationFile, (ImportDeclaration) item, aliases).trim());
		}
		ListRewrite imports = rewrite.getListRewrite(destination, CompilationUnit.IMPORTS_PROPERTY);
		for (Object item : units.get(subclass.file()).imports()) {
			ImportDeclaration declaration = (ImportDeclaration) item;
			String name = declaration.getName().getFullyQualifiedName();
			boolean used = declaration.isOnDemand() ? (declaration.isStatic() ? owners : packages).contains(name)
					: names.contains(name.substring(name.lastIndexOf('.') + 1));
			String text = rewriteText(subclass.file(), declaration, aliases);
			if (used && existing.add(text.trim())) {
				imports.insertLast(rewrite.createStringPlaceholder(text, ASTNode.IMPORT_DECLARATION), null);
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
				|| !sub.modifiers().stream().allMatch(Modifier.class::isInstance)
				|| sub.getModifiers() != base.getModifiers()
				|| !sub.resolveBinding().getPackage().getName().equals(base.resolveBinding().getPackage().getName())
				|| units.get(child.file()).types().size() != 1 || units.get(parent.file()).types().size() != 1
				|| !child.file().getFileName().toString().equals(sub.getName().getIdentifier() + ".java")
				|| !parent.file().getFileName().toString().equals(base.getName().getIdentifier() + ".java")) {
			throw new IOException("Typedef and superclass must be standalone top-level non-generic classes in the "
					+ "same package with matching modifiers; subclass annotations and interfaces are unsupported: "
					+ name);
		}
		for (Object member : sub.bodyDeclarations()) {
			if (!(member instanceof MethodDeclaration constructor) || !constructor.isConstructor()
					|| !constructor.parameters().isEmpty() || !constructor.thrownExceptionTypes().isEmpty()
					|| !constructor.typeParameters().isEmpty()
					|| !constructor.modifiers().stream().allMatch(Modifier.class::isInstance)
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
	}
}
