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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.ToolFactory;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.formatter.CodeFormatter;
import org.eclipse.jdt.core.formatter.DefaultCodeFormatterConstants;
import org.eclipse.jface.text.Document;
import org.eclipse.platform.cleanup.SourceTools;
import org.eclipse.text.edits.TextEdit;

final class GeneratedSources {
	final Map<Path, String> sources = new LinkedHashMap<>();

	private final Path root;
	private final Map<String, String> options = new HashMap<>();

	GeneratedSources(Path root, boolean tabs) {
		this.root = root;
		JavaCore.setComplianceOptions(JavaCore.VERSION_25, options);
		options.put(JavaCore.COMPILER_DOC_COMMENT_SUPPORT, JavaCore.ENABLED);
		options.put(DefaultCodeFormatterConstants.FORMATTER_TAB_CHAR, tabs ? JavaCore.TAB : JavaCore.SPACE);
		options.put(DefaultCodeFormatterConstants.FORMATTER_TAB_SIZE, "4");
		options.put(DefaultCodeFormatterConstants.FORMATTER_INDENTATION_SIZE, "4");
	}

	private void readSources() throws IOException {
		sources.clear();
		sources.putAll(SourceTools.read(List.of(root), StandardCharsets.UTF_8));
	}

	Map<Path, CompilationUnit> parse() throws IOException {
		readSources();
		return SourceTools.parse(sources.keySet(), List.of(root), List.of(), StandardCharsets.UTF_8, options,
				"Cannot analyze generated bindings:");
	}

	String rewrite(Path file, ASTRewrite rewrite) throws IOException {
		return SourceTools.rewrite(file, sources.get(file), rewrite, options);
	}

	void apply(Map<Path, String> changes) throws IOException {
		SourceTools.apply(changes, StandardCharsets.UTF_8);
	}

	void enhance(String accessorStyle) throws IOException {
		Map<Path, CompilationUnit> units;
		if (accessorStyle.equals("none")) {
			readSources();
			units = Map.of();
		} else {
			units = parse();
		}
		CodeFormatter formatter = ToolFactory.createCodeFormatter(options);
		Map<Path, String> changes = new LinkedHashMap<>();
		for (var entry : sources.entrySet()) {
			Path file = entry.getKey();
			CompilationUnit unit = units.get(file);
			String text = unit == null ? entry.getValue() : rewrite(file, StructAccessors.enhance(unit, accessorStyle));
			Document document = new Document(text);
			TextEdit edit = formatter.format(CodeFormatter.K_COMPILATION_UNIT, text, 0, text.length(), 0, "\n");
			if (edit == null) {
				throw new IOException("Cannot format generated source: " + file);
			}
			String formatted = SourceTools.applyEdit(document, edit);
			if (!entry.getValue().equals(formatted)) {
				changes.put(file, formatted);
			}
		}
		apply(changes);
	}
}
