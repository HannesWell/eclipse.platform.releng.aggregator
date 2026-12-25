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
 * Assisted-by: OpenAI GPT-6.1 Sol through Github Copilot
 *******************************************************************************/
package org.eclipse.platform.cleanup;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;

final class JavaSources {
	final List<Path> sourceFolders;
	final Map<Path, String> sources = new LinkedHashMap<>();

	private final ProjectEnvironment environment;
	private final Map<String, String> options = new HashMap<>();

	JavaSources(ProjectEnvironment environment) throws IOException {
		this.environment = environment;
		if (!JavaCore.getAllVersions().contains(environment.sourceLevel())) {
			throw new IllegalArgumentException("JDT does not support Java source level " + environment.sourceLevel()
			+ "; configure clean.sourceLevel explicitly.");
		}
		JavaCore.setComplianceOptions(environment.sourceLevel(), options);
		options.put(JavaCore.COMPILER_DOC_COMMENT_SUPPORT, JavaCore.DISABLED);
		Set<Path> normalized = new LinkedHashSet<>();
		for (Path sourceFolder : environment.sourceFolders()) {
			normalized.add(sourceFolder.toRealPath());
		}
		sourceFolders = List.copyOf(normalized);
		for (Path sourceFolder : sourceFolders) {
			if (sourceFolders.stream()
					.anyMatch(other -> !other.equals(sourceFolder) && sourceFolder.startsWith(other))) {
				throw new IOException("Overlapping source roots are not supported: " + sourceFolder);
			}
		}
		sources.putAll(SourceTools.read(sourceFolders, environment.encoding()));
	}

	Map<Path, CompilationUnit> parse() throws IOException {
		return SourceTools.parse(sources.keySet(), sourceFolders, environment.classpath(), environment.encoding(),
				options, "Source analysis failed; no sources were modified:");
	}

	String rewrite(Path file, ASTRewrite rewrite) throws IOException {
		return SourceTools.rewrite(file, sources.get(file), rewrite, options);
	}

	void apply(Map<Path, String> replacements) throws IOException {
		SourceTools.apply(replacements, environment.encoding());
	}
}
