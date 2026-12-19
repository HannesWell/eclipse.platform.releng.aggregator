/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.jextract;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * A command that prints include directories, either one path list per line or
 * NAME=path-list when environmentVariable is specified. To capture a script's
 * environment, invoke a shell explicitly and print the variable after the script.
 */
public class IncludeProvider {
	private List<String> command = new ArrayList<>();
	private String environmentVariable;
	private String separator = File.pathSeparator;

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
