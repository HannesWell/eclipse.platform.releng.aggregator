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
 *
 * SPDX-License-Identifier: EPL-2.0 and CC0-1.0
 *******************************************************************************/
package org.eclipse.platform.cleanup;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.FileASTRequestor;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.MalformedTreeException;
import org.eclipse.text.edits.TextEdit;

/** Source loading, JDT analysis, and text rewriting shared by the plugins. */
public final class SourceTools {
	private SourceTools() {
	}

	public static Map<Path, String> read(List<Path> roots, Charset encoding) throws IOException {
		Map<Path, String> sources = new LinkedHashMap<>();
		for (Path root : roots) {
			try (var files = Files.walk(root)) {
				for (Path file : files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".java"))
						.sorted().toList()) {
					sources.put(file, Files.readString(file, encoding));
				}
			}
		}
		return sources;
	}

	public static Map<Path, CompilationUnit> parse(Set<Path> files, List<Path> roots, List<Path> classpath,
			Charset encoding, Map<String, String> options, String errorMessage) throws IOException {
		Map<Path, CompilationUnit> units = new LinkedHashMap<>();
		if (files.isEmpty()) {
			return units;
		}
		ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
		parser.setResolveBindings(true);
		parser.setCompilerOptions(options);
		parser.setEnvironment(classpath.stream().map(Path::toString).toArray(String[]::new),
				roots.stream().map(Path::toString).toArray(String[]::new),
				roots.stream().map(_ -> encoding.name()).toArray(String[]::new), true);
		List<String> errors = new ArrayList<>();
		parser.createASTs(files.stream().map(Path::toString).toArray(String[]::new),
				files.stream().map(_ -> encoding.name()).toArray(String[]::new), new String[0],
				new FileASTRequestor() {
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
			throw new IOException(errorMessage + "\n" + String.join("\n", errors));
		}
		return units;
	}

	public static String rewrite(Path file, String source, ASTRewrite rewrite, Map<String, String> options)
			throws IOException {
		Document document = new Document(source);
		try {
			return applyEdit(document, rewrite.rewriteAST(document, options));
		} catch (MalformedTreeException | IOException e) {
			throw new IOException("Failed to rewrite " + file, e);
		}
	}

	public static String applyEdit(Document document, TextEdit edit) throws IOException {
		try {
			edit.apply(document);
		} catch (BadLocationException e) {
			throw new IOException("Cannot edit Java source", e);
		}
		return document.get();
	}

	public static void apply(Map<Path, String> changes, Charset encoding) throws IOException {
		for (var entry : changes.entrySet()) {
			if (entry.getValue() == null) {
				Files.delete(entry.getKey());
			} else {
				Files.writeString(entry.getKey(), entry.getValue(), encoding);
			}
		}
	}
}
