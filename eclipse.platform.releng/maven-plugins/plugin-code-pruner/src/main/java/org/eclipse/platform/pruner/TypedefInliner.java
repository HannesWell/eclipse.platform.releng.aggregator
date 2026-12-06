/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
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

final class TypedefInliner {
	record Result(List<String> renames, Set<Path> changedFiles) {}

	private record TypeSource(Path file, TypeDeclaration declaration) {}
	private record Alias(TypeSource subclass, TypeSource superclass) {}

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
		for (var entry : units.entrySet()) {
			for (Object item : entry.getValue().types()) {
				if (item instanceof TypeDeclaration type && type.resolveBinding() != null) {
					types.put(type.resolveBinding().getQualifiedName(), new TypeSource(entry.getKey(), type));
				}
			}
		}
		List<Alias> aliases = new ArrayList<>();
		Set<Path> participating = new HashSet<>();
		for (String name : requested) {
			TypeSource subclass = types.get(name);
			if (subclass == null) {
				throw new IOException("Typedef subclass not found: " + name);
			}
			ITypeBinding baseBinding = subclass.declaration().resolveBinding().getSuperclass();
			TypeSource superclass = baseBinding == null ? null : types.get(baseBinding.getTypeDeclaration().getQualifiedName());
			if (superclass == null) {
				throw new IOException("Superclass must be a source class in this plugin: " + name);
			}
			checkAlias(subclass, superclass);
			if (!participating.add(subclass.file()) || !participating.add(superclass.file())) {
				throw new IOException("Typedefs cannot share or overlap source classes: " + name);
			}
			aliases.add(new Alias(subclass, superclass));
		}

		Map<Path, String> changes = new LinkedHashMap<>();
		List<String> renames = new ArrayList<>();
		for (Alias alias : aliases) {
			Path parent = alias.superclass().file();
			Path child = alias.subclass().file();
			CompilationUnit unit = units.get(parent);
			ASTRewrite rewrite = ASTRewrite.create(unit.getAST());
			TypeDeclaration base = alias.superclass().declaration();
			String name = alias.subclass().declaration().getName().getIdentifier();
			rewrite.replace(base.getName(), unit.getAST().newSimpleName(name), null);
			for (MethodDeclaration method : base.getMethods()) {
				if (method.isConstructor()) {
					rewrite.replace(method.getName(), unit.getAST().newSimpleName(name), null);
				}
			}
			Javadoc doc = alias.subclass().declaration().getJavadoc();
			String text = doc == null ? null : javaSources.sources.get(child)
					.substring(doc.getStartPosition(), doc.getStartPosition() + doc.getLength());
			rewrite.set(base, TypeDeclaration.JAVADOC_PROPERTY,
					text == null ? null : rewrite.createStringPlaceholder(text, ASTNode.JAVADOC), null);
			if (doc != null) {
				copyDocumentationImports(alias, unit, rewrite);
			}
			changes.put(child, javaSources.rewrite(parent, rewrite));
			changes.put(parent, null);
			renames.add(alias.superclass().declaration().resolveBinding().getQualifiedName()
					+ " -> " + alias.subclass().declaration().resolveBinding().getQualifiedName());
		}
		javaSources.apply(changes, true);
		return new Result(List.copyOf(renames), Set.copyOf(changes.keySet()));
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
}
