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
import java.util.List;

/**
 * A command that prints include directories separated by newlines or the
 * platform path separator. When environmentVariable is set, read the paths
 * from a NAME=path-list line instead.
 */
public class IncludeProvider {
	private final List<String> command = new ArrayList<>();
	private String environmentVariable;

	List<String> command() {
		if (command.isEmpty()) {
			throw new IllegalArgumentException("An includeProvider requires a command.");
		}
		return command;
	}

	String environmentVariable() {
		return environmentVariable;
	}
}
