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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.ToolFactory;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.FileASTRequestor;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.formatter.CodeFormatter;
import org.eclipse.jdt.core.formatter.DefaultCodeFormatterConstants;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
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
		try (var files = Files.walk(root)) {
			for (Path file : files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".java")).sorted()
					.toList()) {
				sources.put(file, Files.readString(file, StandardCharsets.UTF_8));
			}
		}
	}

	Map<Path, CompilationUnit> parse() throws IOException {
		readSources();
		Map<Path, CompilationUnit> units = new LinkedHashMap<>();
		if (sources.isEmpty()) {
			return units;
		}
		ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
		parser.setCompilerOptions(options);
		parser.setResolveBindings(true);
		parser.setEnvironment(new String[0], new String[] { root.toString() },
				new String[] { StandardCharsets.UTF_8.name() }, true);
		List<String> errors = new ArrayList<>();
		String[] encodings = sources.keySet().stream().map(_ -> StandardCharsets.UTF_8.name()).toArray(String[]::new);
		parser.createASTs(sources.keySet().stream().map(Path::toString).toArray(String[]::new), encodings,
				new String[0], new FileASTRequestor() {
					@Override
					public void acceptAST(String path, CompilationUnit unit) {
						for (IProblem problem : unit.getProblems()) {
							if (problem.isError()) {
								errors.add(path + ":" + problem.getSourceLineNumber() + ": " + problem.getMessage());
							}
						}
						units.put(Path.of(path), unit);
					}
				}, null);
		if (!errors.isEmpty()) {
			throw new IOException("Cannot analyze generated bindings:\n" + String.join("\n", errors));
		}
		return units;
	}

	String rewrite(Path file, ASTRewrite rewrite) throws IOException {
		Document document = new Document(sources.get(file));
		return applyEdit(document, rewrite.rewriteAST(document, options));
	}

	void apply(Map<Path, String> changes) throws IOException {
		for (var entry : changes.entrySet()) {
			if (entry.getValue() == null) {
				Files.delete(entry.getKey());
			} else {
				Files.writeString(entry.getKey(), entry.getValue(), StandardCharsets.UTF_8);
			}
		}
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
			String formatted = applyEdit(document, edit);
			if (!entry.getValue().equals(formatted)) {
				changes.put(file, formatted);
			}
		}
		apply(changes);
	}

	static String applyEdit(Document document, TextEdit edit) throws IOException {
		try {
			edit.apply(document);
		} catch (BadLocationException e) {
			throw new IOException("Cannot edit generated source", e);
		}
		return document.get();
	}
}
