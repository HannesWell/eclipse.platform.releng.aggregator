/*******************************************************************************
 * Copyright (c) 2026 Hannes Wellmann and others.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0, available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.platform.jextract;

/** A named jextract inclusion filter. */
public abstract class IncludedElement {
	private String name;

	/** Sets the name when configured as a text-only Maven element. */
	public void set(String name) {
		this.name = name;
	}

	public String getName() {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("Each included element requires a name.");
		}
		return name;
	}

	abstract String option();
}
