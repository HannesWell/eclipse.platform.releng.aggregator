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

/** A C typedef to include, optionally replacing its generated superclass. */
public class TypeDef {
	/** C typedef name passed to --include-typedef. */
	private String name;

	/** Whether to inline the superclass; by default only trivial aliases are inlined. */
	private Boolean inline;

	/** Sets the name when configured as a text-only Maven element. */
	public void set(String name) {
		this.name = name;
	}

	public String getName() {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("Each typeDef requires a name.");
		}
		return name;
	}

	public Boolean isInline() {
		return inline;
	}

	String qualifiedName(String targetPackage) {
		String type = getName();
		return type.contains(".") || targetPackage == null || targetPackage.isBlank() ? type
				: targetPackage + "." + type;
	}
}
