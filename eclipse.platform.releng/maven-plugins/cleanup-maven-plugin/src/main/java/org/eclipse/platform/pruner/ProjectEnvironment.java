/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.project.MavenProject;
import org.eclipse.jdt.core.JavaCore;

record ProjectEnvironment(List<Path> sourceFolders, List<Path> classpath, Charset encoding, String sourceLevel) {
	static ProjectEnvironment create(MavenProject project, List<String> sourceFolders, String sourceLevel, String encoding)
			throws DependencyResolutionRequiredException, IOException {
		List<Path> roots = sourceFolders.stream().map(Path::of)
				.map(project.getBasedir().toPath()::resolve).distinct().toList();
		Path output = Path.of(project.getBuild().getOutputDirectory()).toAbsolutePath().normalize();
		List<Path> classpath = project.getCompileClasspathElements().stream().map(Path::of)
				.filter(path -> !path.toAbsolutePath().normalize().equals(output)).distinct().toList();

		String level = sourceLevel != null && !sourceLevel.isBlank() ? sourceLevel
				: project.getProperties().getProperty("maven.compiler.release");
		if (level == null || level.isBlank()) {
			level = project.getProperties().getProperty("maven.compiler.source");
		}
		if (level == null || level.isBlank()) {
			level = sourceLevelFromJdt(project.getBasedir().toPath());
		}
		if (level == null) {
			level = Integer.toString(Runtime.version().feature());
		}
		Charset charset = encoding == null || encoding.isBlank() ? StandardCharsets.UTF_8 : Charset.forName(encoding);
		return new ProjectEnvironment(roots, classpath, charset, level);
	}

	static String sourceLevelFromJdt(Path basedir) throws IOException {
		Path settings = basedir.resolve(".settings/org.eclipse.jdt.core.prefs");
		if (Files.notExists(settings)) {
			return null;
		}
		Properties properties = new Properties();
		try (InputStream input = Files.newInputStream(settings)) {
			properties.load(input);
		}
		String level = properties.getProperty(JavaCore.COMPILER_SOURCE);
		return level == null || level.isBlank() ? null : level;
	}
}
