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
import java.util.List;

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
				if (Arrays.stream(binding.getDeclaredMethods()).anyMatch(StructAccessors::isAllocator)) {
					if (Arrays.stream(binding.getDeclaredFields()).noneMatch(field -> field.getName().equals(FIELD))) {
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

	private static void addMembers(TypeDeclaration type, String segment, String arena, String style,
			ASTRewrite rewrite) {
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
		addMethod(members, rewrite,
				"public " + type.getName() + "(" + arena + " arena) { this." + FIELD + " = allocate(arena); }");
		addMethod(members, rewrite, "public " + segment + " memorySegment() { return this." + FIELD + "; }");
		MethodDeclaration[] methods = type.getMethods();
		for (MethodDeclaration method : methods) {
			IMethodBinding binding = method.resolveBinding();
			if (binding == null || !Modifier.isPublic(method.getModifiers())
					|| !Modifier.isStatic(method.getModifiers()) || binding.getParameterTypes().length == 0
					|| !binding.getParameterTypes()[0].getQualifiedName().equals(SEGMENT)) {
				continue;
			}
			String name = method.getName().getIdentifier();
			boolean field = Arrays.stream(methods)
					.anyMatch(candidate -> candidate.getName().getIdentifier().equals(name + "$layout"));
			if (!field) {
				continue;
			}
			boolean setter = binding.getReturnType().getName().equals("void");
			String instanceName = style.equals("classic")
					? (setter ? "set" : "get") + Character.toUpperCase(name.charAt(0)) + name.substring(1)
					: name;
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

	private static void addMethod(ListRewrite members, ASTRewrite rewrite, String text) {
		members.insertLast(rewrite.createStringPlaceholder(text, ASTNode.METHOD_DECLARATION), null);
	}
}
