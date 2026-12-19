/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.jextract;

/** A C typedef to include, optionally replacing its generated superclass. */
public class TypeDef {
	/** C typedef name passed to --include-typedef. */
	private String name;

	/** Whether to inline the generated superclass into this typedef. */
	private boolean inline;

	/** Generated Java name, if jextract renamed the C typedef. */
	private String javaName;

	public String getName() {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("Each typeDef requires a name.");
		}
		return name;
	}

	public boolean isInline() {
		return inline;
	}

	String qualifiedName(String targetPackage) {
		String type = javaName == null ? getName() : javaName;
		return type.contains(".") || targetPackage == null || targetPackage.isBlank() ? type
				: targetPackage + "." + type;
	}
}
