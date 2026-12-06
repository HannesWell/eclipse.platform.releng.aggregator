/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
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
 * Prunes declarations not reachable from Java sources outside the selected
 * folder.
 */
@Mojo(name = "remove-unused-code", defaultPhase = LifecyclePhase.PROCESS_SOURCES)
public class PruneMojo extends AbstractMojo {
	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private MavenProject project;

	@Component(role = TychoProject.class, hint = "eclipse-plugin")
	private TychoProject tychoProject;

	/** Folder to modify, as a project-relative path or an absolute path within a source root. */
	@Parameter(property = "clean.sourceFolder", required = true)
	private File sourceFolder;

	/** Report proposed changes without modifying source files. */
	@Parameter(property = "clean.dryRun", defaultValue = "true")
	private boolean dryRun;

	/**
	 * Retain unused fields whose initializers may have side effects or throw
	 * exceptions.
	 */
	@Parameter(property = "clean.preserveFieldInitializers", defaultValue = "false")
	private boolean preserveFieldInitializers;

	/** Fully qualified types whose complete declarations must be retained. */
	@Parameter
	private final List<String> keepTypes = new ArrayList<>();

	/** Java language level; defaults to Tycho's javacSource or the running JDK. */
	@Parameter(property = "clean.sourceLevel")
	private String sourceLevel;

	/** Source encoding used for parsing and rewriting. */
	@Parameter(property = "clean.encoding", defaultValue = "${project.build.sourceEncoding}")
	private String encoding;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		try {
			ProjectEnvironment environment = ProjectEnvironment.create(project, tychoProject, sourceLevel, encoding);
			Path base = project.getBasedir().toPath().toRealPath();
			Path target = sourceFolder.toPath();
			if (!target.isAbsolute()) {
				target = base.resolve(target);
			}
			if (Files.isSymbolicLink(target) || !Files.isDirectory(target)) {
				throw new MojoFailureException("sourceFolder must be an existing non-symlink directory: " + target);
			}
			target = target.toRealPath();
			getLog().info("Selected source location: " + target);
			getLog().warn("Only Java references are considered. Manifest, extension, service and reflection "
					+ "entry points must be listed in keepTypes.");
			if (!preserveFieldInitializers) {
				getLog().warn("Unused fields and their initializer calls will be removed, even if they have side "
						+ "effects. Set clean.preserveFieldInitializers=true to retain potentially effectful initializers.");
			}
			SourcePruner pruner = new SourcePruner(environment.roots(), target, environment.classpath(),
					environment.encoding(), environment.sourceLevel(), keepTypes, preserveFieldInitializers);
			SourcePruner.Plan plan = pruner.plan();
			for (String declaration : plan.removedDeclarations()) {
				getLog().info((dryRun ? "Would remove " : "Removing ") + declaration);
			}
			for (String imported : plan.removedImports()) {
				getLog().info((dryRun ? "Would remove " : "Removing ") + imported);
			}
			if (!dryRun) {
				plan.apply();
			}
			getLog().info((dryRun ? "Dry run: " : "Pruned: ") + plan.removedDeclarations().size() + " declarations and "
					+ plan.removedImports().size() + " imports in "
					+ plan.changes().size() + " files.");
		} catch (IOException | IllegalArgumentException e) {
			throw new MojoExecutionException("Cannot prune plugin sources: " + e.getMessage(), e);
		}
	}
}
