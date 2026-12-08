/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.eclipse.tycho.core.TychoProject;

/**
 * Replaces specified typedef subclasses with their renamed source superclasses
 * and updates Java references in the plugin's source roots.
 */
@Mojo(name = "inline-typedefs", defaultPhase = LifecyclePhase.PROCESS_SOURCES)
public class InlineTypedefMojo extends AbstractMojo {
	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private MavenProject project;

	@Component(role = TychoProject.class, hint = "eclipse-plugin")
	private TychoProject tychoProject;

	/** Fully qualified names of the typedef subclasses to inline. */
	@Parameter(property = "clean.types", required = true)
	private final List<String> types = new ArrayList<>();

	/** Java source level; defaults to Tycho's javacSource, JDT project settings, or the running JDK. */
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
			ProjectEnvironment environment = ProjectEnvironment.create(project, tychoProject, sourceLevel, encoding);
			getLog().warn("References outside this plugin's Java source roots, including metadata and reflection, "
					+ "are not updated.");
			TypedefInliner.Result result = new TypedefInliner(environment, types).inline();
			for (String change : result.renames()) {
				getLog().info("Inlined " + change);
			}
			for (Path file : result.changedFiles()) {
				getLog().info("Updated " + file);
			}
			getLog().info(
					"Inlined: " + result.renames().size() + " typedefs in " + result.changedFiles().size() + " files.");
		} catch (IOException | IllegalArgumentException e) {
			throw new MojoExecutionException("Cannot inline typedefs: " + e.getMessage(), e);
		}
	}
}
