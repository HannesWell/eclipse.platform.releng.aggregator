/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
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
 * Replaces specified typedef subclasses with their renamed source superclasses.
 */
@Mojo(name = "inline-typedefs", defaultPhase = LifecyclePhase.PROCESS_SOURCES)
public class InlineTypedefMojo extends AbstractMojo {
	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private MavenProject project;

	@Component(role = TychoProject.class, hint = "eclipse-plugin")
	private TychoProject tychoProject;

	/** Fully qualified names of the typedef subclasses to inline. */
	@Parameter(property = "clean.types", required = true)
	private List<String> types = new ArrayList<>();

	/** Report proposed changes without modifying source files. */
	@Parameter(property = "clean.dryRun", defaultValue = "true")
	private boolean dryRun;

	/** Java language level; defaults to Tycho's javacSource or the running JDK. */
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
			TypedefInliner.Plan plan = new TypedefInliner(environment, types).plan();
			getLog().warn("Inlining changes superclass names and removes typedef subclasses. References in other "
					+ "bundles, reflection, metadata and binary consumers are not updated.");
			for (String change : plan.renames()) {
				getLog().info((dryRun ? "Would inline " : "Inlining ") + change);
			}
			for (var file : plan.changes().keySet()) {
				getLog().info((dryRun ? "Would update " : "Updating ") + file);
			}
			if (!dryRun) {
				plan.apply();
			}
			getLog().info((dryRun ? "Dry run: " : "Inlined: ") + plan.renames().size()
					+ " typedefs in " + plan.changes().size() + " files.");
		} catch (IOException | IllegalArgumentException e) {
			throw new MojoExecutionException("Cannot inline typedefs: " + e.getMessage(), e);
		}
	}
}
