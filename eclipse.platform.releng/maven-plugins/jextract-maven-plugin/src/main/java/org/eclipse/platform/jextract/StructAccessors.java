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
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;

final class StructAccessors {
	private static final String SEGMENT = "java.lang.foreign.MemorySegment";
	private static final String ARENA = "java.lang.foreign.Arena";
	private static final String FIELD = "$jextract$segment";

	private StructAccessors() {
	}

	static ASTRewrite enhance(CompilationUnit unit, String style) {
		ASTRewrite rewrite = ASTRewrite.create(unit.getAST());
		unit.accept(new ASTVisitor() {
			@Override
			public boolean visit(TypeDeclaration type) {
				if (isStruct(type.resolveBinding())) {
					if (!hasState(type)) {
						addMembers(type, style, rewrite);
					}
				} else if (type.resolveBinding() != null && isStruct(type.resolveBinding().getSuperclass())) {
					// Typedefs inherit the instance API but not the Arena constructor.
					if (Arrays.stream(type.resolveBinding().getDeclaredMethods())
							.noneMatch(method -> method.isConstructor() && method.getParameterTypes().length == 1
							&& method.getParameterTypes()[0].getQualifiedName().equals(ARENA))) {
						addConstructor(type, rewrite);
					}
				}
				return true;
			}
		});
		return rewrite;
	}

	private static boolean isStruct(ITypeBinding type) {
		return type != null && Arrays.stream(type.getDeclaredMethods())
				.anyMatch(method -> method.getName().equals("allocate") && Modifier.isStatic(method.getModifiers())
						&& method.getParameterTypes().length == 1
						&& method.getParameterTypes()[0].getQualifiedName().equals("java.lang.foreign.SegmentAllocator")
						&& method.getReturnType().getQualifiedName().equals(SEGMENT));
	}

	private static boolean hasState(TypeDeclaration type) {
		for (var field : type.getFields()) {
			for (Object item : field.fragments()) {
				var fragment = (org.eclipse.jdt.core.dom.VariableDeclarationFragment) item;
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

	private static void addMembers(TypeDeclaration type, String style, ASTRewrite rewrite) {
		Set<String> signatures = new HashSet<>();
		for (IMethodBinding method : type.resolveBinding().getDeclaredMethods()) {
			signatures.add(signature(method.getName(), List.of(method.getParameterTypes())));
		}
		ListRewrite members = rewrite.getListRewrite(type, TypeDeclaration.BODY_DECLARATIONS_PROPERTY);
		members.insertLast(rewrite.createStringPlaceholder("private final " + SEGMENT + " " + FIELD + ";",
				ASTNode.FIELD_DECLARATION), null);
		for (MethodDeclaration method : type.getMethods()) {
			if (method.isConstructor() && method.parameters().isEmpty()) {
				rewrite.getListRewrite(method.getBody(), Block.STATEMENTS_PROPERTY)
				.insertLast(rewrite.createStringPlaceholder("this." + FIELD + " = " + SEGMENT + ".NULL;",
						ASTNode.EXPRESSION_STATEMENT), null);
			}
		}
		if (!signatures.add(type.getName() + "(" + ARENA + ")")) {
			throw collision(type, "Arena constructor");
		}
		addMethod(members, rewrite, "public " + type.getName() + "(" + ARENA + " arena) { this." + FIELD
				+ " = allocate(java.util.Objects.requireNonNull(arena)); }");
		if (!signatures.add("memorySegment()")) {
			throw collision(type, "memorySegment()");
		}
		addMethod(members, rewrite, "public " + SEGMENT + " memorySegment() { return this." + FIELD + "; }");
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
			for (int i = 0; i < parameters.size(); i++) {
				declarations.add(parameters.get(i).getQualifiedName() + " arg" + i);
				arguments.add("arg" + i);
			}
			String invocation = type.getName() + "." + name + "(" + String.join(", ", arguments) + ");";
			addMethod(members, rewrite, "public " + binding.getReturnType().getQualifiedName() + " " + instanceName
					+ "(" + String.join(", ", declarations) + ") { " + (setter ? "" : "return ") + invocation + " }");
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

	private static void addConstructor(TypeDeclaration type, ASTRewrite rewrite) {
		ListRewrite members = rewrite.getListRewrite(type, TypeDeclaration.BODY_DECLARATIONS_PROPERTY);
		addMethod(members, rewrite, "public " + type.getName() + "(" + ARENA + " arena) { super(arena); }");
	}

	private static void addMethod(ListRewrite members, ASTRewrite rewrite, String text) {
		members.insertLast(rewrite.createStringPlaceholder(text, ASTNode.METHOD_DECLARATION), null);
	}
}
