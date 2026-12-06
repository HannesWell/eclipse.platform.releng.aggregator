/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.FileASTRequestor;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.MalformedTreeException;

final class JavaSources {
	final List<Path> roots;
	final Map<Path, String> sources = new LinkedHashMap<>();

	private final ProjectEnvironment environment;
	private final Map<String, String> options = new HashMap<>();

	JavaSources(ProjectEnvironment environment, boolean documentation) throws IOException {
		this.environment = environment;
		if (!JavaCore.getAllVersions().contains(environment.sourceLevel())) {
			throw new IllegalArgumentException("JDT does not support Java source level " + environment.sourceLevel()
					+ "; configure clean.sourceLevel explicitly.");
		}
		JavaCore.setComplianceOptions(environment.sourceLevel(), options);
		options.put(JavaCore.COMPILER_DOC_COMMENT_SUPPORT, documentation ? JavaCore.ENABLED : JavaCore.DISABLED);
		Set<Path> normalized = new LinkedHashSet<>();
		for (Path root : environment.roots()) {
			if (Files.isSymbolicLink(root) || !Files.isDirectory(root)) {
				throw new IOException("Source root must be an existing non-symlink directory: " + root);
			}
			normalized.add(root.toRealPath());
		}
		roots = List.copyOf(normalized);
		for (Path root : roots) {
			if (roots.stream().anyMatch(other -> !other.equals(root) && root.startsWith(other))) {
				throw new IOException("Overlapping source roots are not supported: " + root);
			}
			try (Stream<Path> files = Files.walk(root)) {
				for (Path file : files.sorted().toList()) {
					if (Files.isSymbolicLink(file)) {
						throw new IOException("Symbolic links in source roots are not supported: " + file);
					}
					if (Files.isRegularFile(file) && file.toString().endsWith(".java")) {
						sources.put(file, Files.readString(file, environment.encoding()));
					}
				}
			}
		}
	}

	Map<Path, CompilationUnit> parse() throws IOException {
		Map<Path, CompilationUnit> units = new LinkedHashMap<>();
		if (sources.isEmpty()) {
			return units;
		}
		ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
		parser.setResolveBindings(true);
		parser.setCompilerOptions(options);
		parser.setEnvironment(environment.classpath().stream().map(Path::toString).toArray(String[]::new),
				roots.stream().map(Path::toString).toArray(String[]::new),
				roots.stream().map(_ -> environment.encoding().name()).toArray(String[]::new), true);
		List<String> errors = new ArrayList<>();
		parser.createASTs(sources.keySet().stream().map(Path::toString).toArray(String[]::new),
				sources.keySet().stream().map(_ -> environment.encoding().name()).toArray(String[]::new), new String[0],
				new FileASTRequestor() {
					@Override
					public void acceptAST(String sourceFilePath, CompilationUnit unit) {
						for (IProblem problem : unit.getProblems()) {
							if (problem.isError()) {
								errors.add(sourceFilePath + ":" + problem.getSourceLineNumber() + ": " + problem.getMessage());
							}
						}
						units.put(Path.of(sourceFilePath), unit);
					}
				}, null);
		if (!errors.isEmpty()) {
			throw new IOException("Source analysis failed; no sources were modified:\n" + String.join("\n", errors));
		}
		return units;
	}

	String rewrite(Path file, ASTRewrite rewrite) throws IOException {
		Document document = new Document(sources.get(file));
		try {
			rewrite.rewriteAST(document, options).apply(document);
		} catch (MalformedTreeException | BadLocationException e) {
			throw new IOException("Cannot rewrite " + file, e);
		}
		return document.get();
	}

	void apply(Map<Path, String> replacements) throws IOException {
		// Write replacements before deleting the source classes they replace.
		for (var entry : replacements.entrySet()) {
			if (entry.getValue() != null) {
				Files.writeString(entry.getKey(), entry.getValue(), environment.encoding());
			}
		}
		for (var entry : replacements.entrySet()) {
			if (entry.getValue() == null) {
				Files.delete(entry.getKey());
			}
		}
	}
}
