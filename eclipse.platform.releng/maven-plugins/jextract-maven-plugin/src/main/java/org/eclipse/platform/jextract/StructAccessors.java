/*******************************************************************************
 * Copyright (c) 2026 Hannes Wellmann and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * AI Disclosure: This file was largely AI-generated. The AI-generated
 * portions are made available under CC0-1.0 and not subject to the
 * project's licence. The human contributor has reviewed and verified
 * that the code is correct.

 * SPDX-License-Identifier: EPL-2.0 and CC0-1.0
 * Assisted-by: OpenAI GPT-6 Luna through Github Copilot
 *
 *******************************************************************************/
package org.eclipse.platform.jextract;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;

final class StructAccessors {
	private static final String SEGMENT = MemorySegment.class.getName();
	private static final String ARENA = Arena.class.getName();
	private static final String FIELD = "$jextract$segment";

	private StructAccessors() {
	}

	static ASTRewrite enhance(CompilationUnit unit, String style) {
		ASTRewrite rewrite = ASTRewrite.create(unit.getAST());
		unit.accept(new ASTVisitor() {
			private String arena;
			private String segment;

			@Override
			public boolean visit(TypeDeclaration type) {
				ITypeBinding binding = type.resolveBinding();
				if (binding == null) {
					return true;
				}
				var allocator = Arrays.stream(type.getMethods()).filter(method -> isAllocator(method.resolveBinding()))
						.findFirst();
				if (allocator.isPresent()) {
					if (!hasState(type)) {
						if (segment == null) {
							segment = importedType(unit, rewrite, MemorySegment.class);
						}
						addMembers(type, segment, arena(), style, rewrite);
					}
					return true;
				}
				ITypeBinding parent = binding.getSuperclass();
				if (parent != null
						&& Arrays.stream(parent.getDeclaredMethods()).anyMatch(StructAccessors::isAllocator)) {
					// Typedefs inherit the instance API but not the Arena constructor.
					if (Arrays.stream(binding.getDeclaredMethods())
							.noneMatch(method -> method.isConstructor() && method.getParameterTypes().length == 1
							&& method.getParameterTypes()[0].getQualifiedName().equals(ARENA))) {
						ListRewrite members = rewrite.getListRewrite(type, TypeDeclaration.BODY_DECLARATIONS_PROPERTY);
						addMethod(members, rewrite,
								"public " + type.getName() + "(" + arena() + " arena) { super(arena); }");
					}
				}
				return true;
			}

			private String arena() {
				if (arena == null) {
					arena = importedType(unit, rewrite, Arena.class);
				}
				return arena;
			}
		});
		return rewrite;
	}

	private static boolean isAllocator(IMethodBinding method) {
		return method != null && method.getName().equals("allocate") && Modifier.isStatic(method.getModifiers())
				&& method.getParameterTypes().length == 1
				&& method.getParameterTypes()[0].getQualifiedName().equals(SegmentAllocator.class.getName())
				&& method.getReturnType().getQualifiedName().equals(SEGMENT);
	}

	private static String importedType(CompilationUnit unit, ASTRewrite rewrite, Class<?> importedType) {
		String simpleName = importedType.getSimpleName();
		String qualifiedName = importedType.getName();
		boolean[] conflict = { false };
		unit.accept(new ASTVisitor() {
			@Override
			public boolean visit(TypeDeclaration declaration) {
				ITypeBinding type = declaration.resolveBinding();
				for (ITypeBinding parent = type == null ? null : type.getSuperclass(); parent != null; parent = parent
						.getSuperclass()) {
					if (Arrays.stream(parent.getDeclaredTypes()).anyMatch(member -> member.getName().equals(simpleName)
							&& !member.getQualifiedName().equals(qualifiedName))) {
						conflict[0] = true;
					}
				}
				return true;
			}

			@Override
			public boolean visit(SimpleName name) {
				if (!conflict[0] && name.getIdentifier().equals(simpleName)
						&& name.resolveBinding() instanceof ITypeBinding type
						&& !type.getErasure().getQualifiedName().equals(qualifiedName)) {
					conflict[0] = true;
				}
				return false;
			}
		});
		if (conflict[0]) {
			return qualifiedName;
		}
		for (Object item : unit.imports()) {
			ImportDeclaration declaration = (ImportDeclaration) item;
			if (!declaration.isStatic() && !declaration.isOnDemand()
					&& declaration.getName().getFullyQualifiedName().equals(qualifiedName)) {
				return simpleName;
			}
		}
		// An explicit import also disambiguates unused same-package and wildcard
		// imports.
		ImportDeclaration declaration = unit.getAST().newImportDeclaration();
		declaration.setName(unit.getAST().newName(qualifiedName));
		rewrite.getListRewrite(unit, CompilationUnit.IMPORTS_PROPERTY).insertLast(declaration, null);
		return simpleName;
	}

	private static boolean hasState(TypeDeclaration type) {
		for (var field : type.getFields()) {
			for (Object item : field.fragments()) {
				var fragment = (VariableDeclarationFragment) item;
				if (fragment.getName().getIdentifier().equals(FIELD)) {
					boolean generated = Arrays.stream(type.resolveBinding().getDeclaredMethods())
							.anyMatch(method -> method.getName().equals("memorySegment")
									&& method.getParameterTypes().length == 0
									&& method.getReturnType().getQualifiedName().equals(SEGMENT));
					if (!generated) {
						throw new IllegalArgumentException(
								"Struct field conflicts with generated state: " + type.getName());
					}
					return true;
				}
			}
		}
		return false;
	}

	private static void addMembers(TypeDeclaration type, String segment, String arena, String style,
			ASTRewrite rewrite) {
		Set<String> signatures = new HashSet<>();
		for (IMethodBinding method : type.resolveBinding().getDeclaredMethods()) {
			signatures.add(signature(method.getName(), List.of(method.getParameterTypes())));
		}
		ListRewrite members = rewrite.getListRewrite(type, TypeDeclaration.BODY_DECLARATIONS_PROPERTY);
		members.insertLast(rewrite.createStringPlaceholder("private final " + segment + " " + FIELD + ";",
				ASTNode.FIELD_DECLARATION), null);
		for (MethodDeclaration method : type.getMethods()) {
			if (method.isConstructor() && method.parameters().isEmpty()) {
				rewrite.getListRewrite(method.getBody(), Block.STATEMENTS_PROPERTY)
				.insertLast(rewrite.createStringPlaceholder("this." + FIELD + " = " + segment + ".NULL;",
						ASTNode.EXPRESSION_STATEMENT), null);
			}
		}
		if (!signatures.add(type.getName() + "(" + ARENA + ")")) {
			throw collision(type, "Arena constructor");
		}
		addMethod(members, rewrite,
				"public " + type.getName() + "(" + arena + " arena) { this." + FIELD + " = allocate(arena); }");
		if (!signatures.add("memorySegment()")) {
			throw collision(type, "memorySegment()");
		}
		addMethod(members, rewrite, "public " + segment + " memorySegment() { return this." + FIELD + "; }");
		for (MethodDeclaration method : type.getMethods()) {
			IMethodBinding binding = method.resolveBinding();
			if (binding == null || !Modifier.isPublic(method.getModifiers())
					|| !Modifier.isStatic(method.getModifiers()) || binding.getParameterTypes().length == 0
					|| !binding.getParameterTypes()[0].getQualifiedName().equals(SEGMENT)) {
				continue;
			}
			String name = method.getName().getIdentifier();
			boolean field = Arrays.stream(type.getMethods())
					.anyMatch(candidate -> candidate.getName().getIdentifier().equals(name + "$layout"));
			if (!field) {
				continue;
			}
			boolean setter = binding.getReturnType().getName().equals("void");
			String instanceName = style.equals("classic")
					? (setter ? "set" : "get") + Character.toUpperCase(name.charAt(0)) + name.substring(1)
					: name;
			List<ITypeBinding> parameters = Arrays.asList(binding.getParameterTypes()).subList(1,
					binding.getParameterTypes().length);
			String signature = signature(instanceName, parameters);
			if (!signatures.add(signature) || objectMethod(instanceName, parameters)) {
				throw collision(type, signature);
			}
			List<String> declarations = new ArrayList<>();
			List<String> arguments = new ArrayList<>(List.of("this." + FIELD));
			for (Object item : method.parameters().subList(1, method.parameters().size())) {
				var parameter = (SingleVariableDeclaration) item;
				String argument = "arg" + (arguments.size() - 1);
				String parameterType = parameter.getType().resolveBinding().getQualifiedName().equals(SEGMENT) ? segment
						: parameter.getType().toString();
				declarations.add(parameterType + " " + argument);
				arguments.add(argument);
			}
			String invocation = type.getName() + "." + name + "(" + String.join(", ", arguments) + ");";
			String returnType = binding.getReturnType().getQualifiedName().equals(SEGMENT) ? segment
					: method.getReturnType2().toString();
			addMethod(members, rewrite, "public " + returnType + " " + instanceName + "("
					+ String.join(", ", declarations) + ") { " + (setter ? "" : "return ") + invocation + " }");
		}
	}

	private static String signature(String name, List<ITypeBinding> parameters) {
		return name + "(" + String.join(",", parameters.stream().map(t -> t.getErasure().getQualifiedName()).toList())
		+ ")";
	}

	private static boolean objectMethod(String name, List<ITypeBinding> parameters) {
		return parameters.isEmpty()
				&& Set.of("getClass", "hashCode", "toString", "clone", "finalize", "notify", "notifyAll", "wait")
				.contains(name)
				|| name.equals("wait");
	}

	private static IllegalArgumentException collision(TypeDeclaration type, String signature) {
		return new IllegalArgumentException("Instance accessor conflicts in " + type.getName() + ": " + signature
				+ ". Try the other accessorStyle or rename the C field in the input header.");
	}

	private static void addMethod(ListRewrite members, ASTRewrite rewrite, String text) {
		members.insertLast(rewrite.createStringPlaceholder(text, ASTNode.METHOD_DECLARATION), null);
	}
}
