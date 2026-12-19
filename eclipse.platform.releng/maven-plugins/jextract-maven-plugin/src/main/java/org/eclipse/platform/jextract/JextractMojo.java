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

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.inject.Inject;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.apache.maven.toolchain.Toolchain;
import org.apache.maven.toolchain.ToolchainManager;
import org.codehaus.plexus.util.Os;
import org.eclipse.platform.jextract.IncludedElement.TypeDef;

/**
 * Runs OpenJDK jextract and optionally enhances the generated structs. Requires
 * Java 25 or later to run Maven. The tool is not downloaded: configure an
 * executable, a Maven toolchain, or PATH. For example:
 *
 * <pre>
 * &lt;configuration&gt;
 *   &lt;headers&gt;&lt;header&gt;example.h&lt;/header&gt;&lt;/headers&gt;
 *   &lt;targetPackage&gt;example.bindings&lt;/targetPackage&gt;
 *   &lt;includedElements&gt;
 *     &lt;struct&gt;_Point&lt;/struct&gt;
 *     &lt;typeDef&gt;Point&lt;/typeDef&gt;
 *     &lt;function&gt;movePoint&lt;/function&gt;
 *     &lt;typeDef&gt;&lt;name&gt;Other&lt;/name&gt;&lt;inline&gt;false&lt;/inline&gt;&lt;/typeDef&gt;
 *   &lt;/includedElements&gt;
 *   &lt;accessorStyle&gt;classic&lt;/accessorStyle&gt;
 * &lt;/configuration&gt;
 * </pre>
 *
 * Type definitions are jextract include filters, and therefore restrict the
 * generated symbols in the same way as other {@code --include} options.
 * Generated instance accessors coexist with jextract's static API. Their
 * constructors allocate in the supplied Arena; closing the Arena is the
 * caller's responsibility.
 */
@Mojo(name = "generate", defaultPhase = LifecyclePhase.GENERATE_SOURCES, threadSafe = true, configurator = "jextract")
public class JextractMojo extends AbstractMojo {
	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private MavenProject project;

	@Parameter(defaultValue = "${session}", readonly = true, required = true)
	private MavenSession session;

	@Inject
	private ToolchainManager toolchainManager;

	/** Executable path or command; takes precedence over toolchains and PATH. */
	@Parameter(property = "jextract.executable")
	private Path executable;

	/**
	 * Maven toolchain requirements, e.g. version and vendor. A Maven toolchain
	 * factory for the {@code jextract} type must be registered, and the matching
	 * toolchain must provide a tool named jextract.
	 */
	@Parameter
	private final Map<String, String> toolchain = new LinkedHashMap<>();

	/** Header operands, including jextract's special &lt;header.h&gt; notation. */
	@Parameter
	private final List<String> headers = new ArrayList<>();

	@Parameter(defaultValue = "${project.build.directory}/generated-sources/jextract", required = true)
	private Path outputDirectory;

	@Parameter
	private String targetPackage;

	@Parameter
	private String headerClassName;

	@Parameter
	private String symbolsClassName;

	@Parameter
	private final List<Path> includeDirectories = new ArrayList<>();

	/** Macro definitions, e.g. NAME or NAME=value. */
	@Parameter
	private final List<String> defineMacros = new ArrayList<>();

	/** Library names or colon-prefixed paths, as accepted by --library. */
	@Parameter
	private final List<String> libraries = new ArrayList<>();

	@Parameter
	private boolean useSystemLoadLibrary;

	@Parameter
	private boolean copyComments;

	@Parameter
	private Path dumpIncludes;

	/** macOS framework search directories (-F). */
	@Parameter
	private final List<Path> frameworkDirectories = new ArrayList<>();

	@Parameter
	private final List<String> frameworks = new ArrayList<>();

	/**
	 * Inclusion filters in any order: function, constant, struct, union, variable,
	 * and typeDef. Entries may be text or elements with a name. For typeDef,
	 * trivial aliases are inlined by default; set inline to false to retain one, or
	 * true to require inlining.
	 */
	@Parameter
	private final List<IncludedElement> includedElements = new ArrayList<>();

	/**
	 * Additional CLI tokens, passed without shell expansion. Supports every
	 * installed jextract option, including @argument-files, --help and --version.
	 * When using an argument file, configure outputDirectory and targetPackage to
	 * match any corresponding options in the file.
	 */
	@Parameter
	private final List<String> arguments = new ArrayList<>();

	/**
	 * Windows includes for this JVM's architecture: oldest, latest, or e.g.
	 * 2022/Community.
	 */
	@Parameter(alias = "add-windows-includes", property = "jextract.addWindowsIncludes")
	private String addWindowsIncludes;

	/**
	 * Commands printing include directories, cached per Maven session. Commands run
	 * from the session's execution root, not each reactor module. Each provider
	 * accepts a list of command tokens and an optional environmentVariable. Without
	 * it, stdout contains paths separated by newlines or the platform path
	 * separator; otherwise it contains a line of the form NAME=path-list.
	 */
	@Parameter
	private final List<IncludeProvider> includeProviders = new ArrayList<>();

	/// If instance field accessors should be added for generated structs/unions (by
	/// default jextract only generates only static accessors which receive
	/// `MemorySegments`):
	/// - `none` - do not generate instance field accessors
	/// - `classic` -- classically setter and getter method like `int getX()` or
	///   `setX(int x)`
	/// - `compact` -- generate compact record like getters and setter `int x()` and
	///   `x(int x)`
	/// 
	/// 
	@Parameter(defaultValue = "none", property = "jextract.structFieldAccessors")
	private String structAccessors;

	/** Reformat generated Java indentation with tabs; false uses spaces. */
	@Parameter(defaultValue = "true")
	private boolean useTabs;

	@Override
	public void execute() throws MojoExecutionException {
		try {
			if (!Set.of("none", "classic", "compact").contains(structAccessors)) {
				throw new IllegalArgumentException("accessorStyle must be none, classic or compact.");
			}
			Path directory = project.getBasedir().toPath();
			String rawOutput = argumentValue("--output", null);
			Path output = (rawOutput == null ? outputDirectory : directory.resolve(rawOutput)).toAbsolutePath()
					.normalize();
			String rawPackage = argumentValue("--target-package", "-t");
			String generatedPackage = rawPackage == null ? targetPackage : rawPackage;
			List<String> command = command(findExecutable().toString(), rawOutput == null ? output : null,
					rawPackage == null ? targetPackage : null);
			Path root = Path.of(session.getExecutionRootDirectory());
			if (addWindowsIncludes != null && !addWindowsIncludes.isBlank()) {
				addPaths(command, "--include-dir",
						IncludeDiscovery.windows(session, addWindowsIncludes, root, getLog()));
			}
			for (IncludeProvider provider : includeProviders) {
				addPaths(command, "--include-dir", IncludeDiscovery.query(session, provider.command(), root,
						provider.environmentVariable(), File.pathSeparator, getLog()));
			}
			command.addAll(arguments);
			command.addAll(headers);
			Commands.run(command, directory, getLog(), false);
			if (dumpIncludes != null || arguments.stream().anyMatch(
					argument -> Set.of("--help", "-h", "-?", "--version", "--dump-includes").contains(argument)
							|| argument.startsWith("--dump-includes="))) {
				return;
			}
			GeneratedSources sources = new GeneratedSources(output, useTabs);
			Map<String, Boolean> inline = new LinkedHashMap<>();
			for (IncludedElement element : includedElements) {
				if (element instanceof TypeDef type) {
					inline.put(type.qualifiedName(generatedPackage), type.isInline());
				}
			}
			if (inline.values().stream().anyMatch(value -> !Boolean.FALSE.equals(value))) {
				new TypedefInliner(sources, inline).inline().forEach(name -> getLog().info("Inlined " + name));
			}
			sources.enhance(structAccessors);
			project.addCompileSourceRoot(output.toString());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new MojoExecutionException("jextract interrupted", e);
		} catch (IOException | IllegalArgumentException | IllegalStateException e) {
			throw new MojoExecutionException("Cannot generate jextract bindings: " + e.getMessage(), e);
		}
	}

	private List<String> command(String tool, Path output, String packageName) {
		List<String> command = new ArrayList<>(List.of(tool));
		add(command, "--output", output);
		add(command, "--target-package", packageName);
		add(command, "--header-class-name", headerClassName);
		add(command, "--symbols-class-name", symbolsClassName);
		add(command, "--dump-includes", dumpIncludes);
		addPaths(command, "--include-dir", includeDirectories);
		add(command, "--define-macro", defineMacros);
		add(command, "--library", libraries);
		addPaths(command, "-F", frameworkDirectories);
		add(command, "--framework", frameworks);
		for (IncludedElement element : includedElements) {
			add(command, element.option(), element.getName());
		}
		if (useSystemLoadLibrary) {
			command.add("--use-system-load-library");
		}
		if (copyComments) {
			command.add("--copy-comments");
		}
		return command;
	}

	private Path findExecutable() throws IOException {
		if (executable != null && !executable.toString().isBlank()) {
			return executable.isAbsolute() || executable.getParent() == null ? executable
					: project.getBasedir().toPath().resolve(executable);
		}
		List<Toolchain> candidates = new ArrayList<>();
		Toolchain selected = toolchainManager.getToolchainFromBuildContext("jextract", session);
		if (selected != null && toolchain.isEmpty()) {
			candidates.add(selected);
		}
		candidates.addAll(toolchainManager.getToolchains(session, "jextract", toolchain));
		boolean isWindows = Os.isFamily(Os.FAMILY_WINDOWS);
		for (Toolchain candidate : candidates) {
			String tool = candidate.findTool("jextract");
			if (tool == null && isWindows) {
				tool = candidate.findTool("jextract.bat");
			}
			if (tool != null) {
				return Path.of(tool);
			}
		}
		if (!toolchain.isEmpty()) {
			throw new IOException("No matching jextract Maven toolchain provides jextract: " + toolchain);
		}
		return Path.of(isWindows ? "jextract.bat" : "jextract");
	}

	private static void add(List<String> command, String option, List<String> values) {
		values.forEach(value -> add(command, option, value));
	}

	private static void addPaths(List<String> command, String option, List<Path> paths) {
		paths.forEach(path -> add(command, option, path));
	}

	private String argumentValue(String option, String shortOption) {
		String result = null;
		for (int i = 0; i < arguments.size(); i++) {
			String argument = arguments.get(i);
			if (argument.equals(option) || argument.equals(shortOption)) {
				if (++i >= arguments.size()) {
					throw new IllegalArgumentException("Missing value for " + argument);
				}
				result = arguments.get(i);
			} else if (shortOption != null && argument.startsWith(shortOption)
					&& argument.length() > shortOption.length()) {
				result = argument.substring(shortOption.length());
			}
		}
		return result;
	}

	private static void add(List<String> command, String option, String value) {
		if (value != null) {
			command.add(option);
			command.add(value);
		}
	}

	private static void add(List<String> command, String option, Path path) {
		if (path != null) {
			add(command, option, path.toString());
		}
	}
}
