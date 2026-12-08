/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.project.MavenProject;
import org.eclipse.tycho.ReactorProject;
import org.eclipse.tycho.core.BundleProject;
import org.eclipse.tycho.core.TychoProject;
import org.eclipse.tycho.core.osgitools.DefaultReactorProject;
import org.eclipse.tycho.core.osgitools.project.BuildOutputJar;
import org.eclipse.tycho.core.osgitools.project.EclipsePluginProject;

record ProjectEnvironment(List<Path> roots, List<Path> classpath, Charset encoding, String sourceLevel) {
	static ProjectEnvironment create(MavenProject project, TychoProject tychoProject, String sourceLevel,
			String encoding) throws MojoFailureException {

		// @Mojo(
		// name = "inspect-jars",
		// defaultPhase = LifecyclePhase.PROCESS_CLASSES,
		// requiresDependencyResolution = ResolutionScope.COMPILE_PLUS_RUNTIME
		// )

		Set<Artifact> artifacts = project.getArtifacts();
		List<File> dependencyJars = artifacts.stream().map(Artifact::getFile)
				.filter(file -> file != null && file.getName().endsWith(".jar")).toList();
		// todo: use that?

		if (!"eclipse-plugin".equals(project.getPackaging())) {
			throw new MojoFailureException("The goal requires eclipse-plugin packaging.");
		}
		if (!(tychoProject instanceof BundleProject bundleProject)) {
			throw new MojoFailureException("Tycho's eclipse-plugin project component is unavailable.");
		}
		ReactorProject reactor = DefaultReactorProject.adapt(project);
		EclipsePluginProject plugin = bundleProject.getEclipsePluginProject(reactor);
		if (!plugin.getBuildProperties().getSourceExcludes().isEmpty()
				|| plugin.getOutputJars().stream().anyMatch(jar -> !jar.getFilesToExclude().isEmpty())) {
			throw new MojoFailureException("Source exclusions are not supported.");
		}
		List<Path> roots = plugin.getOutputJars().stream().flatMap(jar -> jar.getSourceFolders().stream())
				.map(File::toPath).distinct().toList();
		List<Path> outputs = plugin.getOutputJars().stream().map(BuildOutputJar::getOutputDirectory).map(File::toPath)
				.map(path -> path.toAbsolutePath().normalize()).toList();
		List<Path> classpath = bundleProject.getClasspath(reactor).stream()
				.filter(entry -> entry.getMavenProject() == null || !entry.getMavenProject().sameProject(reactor))
				.flatMap(entry -> entry.getLocations().stream()).map(File::toPath)
				.filter(path -> !outputs.contains(path.toAbsolutePath().normalize())).distinct().toList();

		String level = sourceLevel != null ? sourceLevel : plugin.getBuildProperties().getJavacSource();
		if (level == null || level.isBlank()) {
			level = Integer.toString(Runtime.version().feature());
		}
		Charset charset = encoding == null || encoding.isBlank() ? StandardCharsets.UTF_8 : Charset.forName(encoding);
		return new ProjectEnvironment(roots, classpath, charset, level);
	}
}
