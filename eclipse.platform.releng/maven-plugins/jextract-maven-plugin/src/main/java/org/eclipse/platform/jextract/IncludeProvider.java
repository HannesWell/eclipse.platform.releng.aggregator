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

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * A command that prints include directories, either one path list per line or
 * NAME=path-list when environmentVariable is specified. To capture a script's
 * environment, invoke a shell explicitly and print the variable after the
 * script.
 */
public class IncludeProvider {
	private final List<String> command = new ArrayList<>();
	private String environmentVariable;
	private final String separator = File.pathSeparator;

	List<String> command() {
		if (command.isEmpty()) {
			throw new IllegalArgumentException("An includeProvider requires a command.");
		}
		return List.copyOf(command);
	}

	String environmentVariable() {
		return environmentVariable;
	}

	String separator() {
		if (separator.isEmpty()) {
			throw new IllegalArgumentException("Include provider separator must not be empty.");
		}
		return separator;
	}
}
