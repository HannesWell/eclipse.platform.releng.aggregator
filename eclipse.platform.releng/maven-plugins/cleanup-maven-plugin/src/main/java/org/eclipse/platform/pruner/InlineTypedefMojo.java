/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;

/**
 * Replaces specified typedef subclasses with their renamed source superclasses
 * and updates Java references in the plugin's source roots.
 */
@Mojo(name = "inline-typedefs", defaultPhase = LifecyclePhase.PROCESS_SOURCES,
		requiresDependencyResolution = ResolutionScope.COMPILE)
public class InlineTypedefMojo extends AbstractMojo {
	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private MavenProject project;

	/**
	 * Source folders to analyze, relative to the project or absolute. Defaults to
	 * Maven's compile source roots; configure all folders if they differ.
	 */
	@Parameter(defaultValue = "${project.compileSourceRoots}", required = true)
	private List<String> sourceFolders;

	/** Fully qualified names of the typedef subclasses to inline. */
	@Parameter(property = "clean.types", required = true)
	private final List<String> types = new ArrayList<>();

	/**
	 * Java source level; defaults to Maven's compiler release/source properties,
	 * JDT project settings, or the running JDK.
	 */
	@Parameter(property = "clean.sourceLevel")
	private String sourceLevel;

	/** Source encoding used for parsing and rewriting. */
	@Parameter(property = "clean.encoding", defaultValue = "${project.build.sourceEncoding}")
	private String encoding;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		if (types == null || types.isEmpty()) {
			throw new MojoFailureException("Configure at least one fully qualified typedef subclass in types.");
		}
		try {
			ProjectEnvironment environment = ProjectEnvironment.create(project, sourceFolders, sourceLevel, encoding);
			List<String> uniqueTypes = types.stream().filter(t -> !t.isBlank()).distinct().toList();
			TypedefInliner.Result result = new TypedefInliner(environment, uniqueTypes).inline();
			for (String change : result.renames()) {
				getLog().info("Inlined " + change);
			}
			for (Path file : result.changedFiles()) {
				getLog().info("Updated " + file);
			}
			getLog().info(
					"Inlined: " + result.renames().size() + " typedefs in " + result.changedFiles().size() + " files.");
		} catch (DependencyResolutionRequiredException | IOException | IllegalArgumentException e) {
			throw new MojoExecutionException("Cannot inline typedefs: " + e.getMessage(), e);
		}
	}
}
