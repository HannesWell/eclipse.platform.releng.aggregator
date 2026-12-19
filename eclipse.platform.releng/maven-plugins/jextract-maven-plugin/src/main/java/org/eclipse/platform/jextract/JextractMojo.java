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
import java.nio.file.Files;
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

/**
 * Runs OpenJDK jextract and optionally enhances the generated structs. The tool
 * is not downloaded: configure an executable, a Maven toolchain, or PATH. For
 * example:
 *
 * <pre>
 * &lt;configuration&gt;
 *   &lt;headers&gt;&lt;header&gt;example.h&lt;/header&gt;&lt;/headers&gt;
 *   &lt;targetPackage&gt;example.bindings&lt;/targetPackage&gt;
 *   &lt;typeDefs&gt;&lt;typeDef&gt;&lt;name&gt;Point&lt;/name&gt;&lt;inline&gt;true&lt;/inline&gt;&lt;/typeDef&gt;&lt;/typeDefs&gt;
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
@Mojo(name = "generate", defaultPhase = LifecyclePhase.GENERATE_SOURCES, threadSafe = true)
public class JextractMojo extends AbstractMojo {
	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private MavenProject project;

	@Parameter(defaultValue = "${session}", readonly = true, required = true)
	private MavenSession session;

	@Inject
	private ToolchainManager toolchainManager;

	/** Executable path or command; takes precedence over toolchains and PATH. */
	@Parameter(property = "jextract.executable")
	private String executable;

	/**
	 * Maven toolchain requirements, e.g. version and vendor. Both jextract and jdk
	 * toolchains are searched for a tool named jextract. A standard jdk toolchain
	 * can point its jdkHome at a jextract distribution.
	 */
	@Parameter
	private final Map<String, String> toolchain = new LinkedHashMap<>();

	/** Header paths, including jextract's special &lt;header.h&gt; notation. */
	@Parameter
	private final List<String> headers = new ArrayList<>();

	@Parameter(defaultValue = "${project.build.directory}/generated-sources/jextract", required = true)
	private File outputDirectory;

	/** Working directory, also used to locate compile_flags.txt. */
	@Parameter(defaultValue = "${project.basedir}", required = true)
	private File workingDirectory;

	@Parameter
	private String targetPackage;

	@Parameter
	private String headerClassName;

	@Parameter
	private String symbolsClassName;

	@Parameter
	private final List<String> includeDirectories = new ArrayList<>();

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
	private String dumpIncludes;

	/** macOS framework search directories (-F). */
	@Parameter
	private final List<String> frameworkDirectories = new ArrayList<>();

	@Parameter
	private final List<String> frameworks = new ArrayList<>();

	@Parameter
	private final List<String> functions = new ArrayList<>();

	@Parameter
	private final List<String> constants = new ArrayList<>();

	@Parameter
	private final List<String> structs = new ArrayList<>();

	@Parameter
	private final List<String> unions = new ArrayList<>();

	@Parameter
	private final List<String> variables = new ArrayList<>();

	/** C typedef filters, each with name, optional javaName and inline flag. */
	@Parameter
	private final List<TypeDef> typeDefs = new ArrayList<>();

	/**
	 * Additional CLI tokens, passed without shell expansion. Supports every
	 * installed jextract option, including @argument-files, -J options, --help and
	 * --version. When using an argument file, configure outputDirectory and
	 * targetPackage to match any corresponding options in the file.
	 */
	@Parameter
	private final List<String> arguments = new ArrayList<>();

	/** Extra environment variables for jextract and include providers. */
	@Parameter
	private final Map<String, String> environment = new LinkedHashMap<>();

	/** Windows SDK/MSVC includes: oldest, latest, or e.g. 2022/Community. */
	@Parameter(alias = "add-windows-includes", property = "jextract.addWindowsIncludes")
	private String addWindowsIncludes;

	@Parameter(defaultValue = "x64")
	private String windowsArchitecture;

	/**
	 * Commands printing include directories, cached per Maven session. Commands run
	 * from the session's execution root, not each reactor module. Each provider
	 * accepts a list of command tokens and optionally environmentVariable and
	 * separator fields. Without environmentVariable, stdout contains paths
	 * separated by the platform path separator or newlines; otherwise it contains a
	 * line of the form NAME=path-list.
	 */
	@Parameter
	private final List<IncludeProvider> includeProviders = new ArrayList<>();

	/**
	 * Instance accessors on generated structs/unions: none, classic (getX/setX), or
	 * compact (X()/X(value)). Constructors accept the caller's Arena.
	 */
	@Parameter(defaultValue = "none", property = "jextract.accessorStyle")
	private String accessorStyle;

	/** Reformat generated Java indentation with tabs; false uses spaces. */
	@Parameter(defaultValue = "true")
	private boolean useTabs;

	@Parameter(defaultValue = "4")
	private int indentationSize;

	@Parameter(defaultValue = "300")
	private int timeoutSeconds;

	@Override
	public void execute() throws MojoExecutionException {
		try {
			if (!Set.of("none", "classic", "compact").contains(accessorStyle)) {
				throw new IllegalArgumentException("accessorStyle must be none, classic or compact.");
			}
			if (indentationSize <= 0) {
				throw new IllegalArgumentException("indentationSize must be positive.");
			}
			Path directory = workingDirectory.toPath().toAbsolutePath().normalize();
			Path output = outputDirectory.toPath().toAbsolutePath().normalize();
			List<String> command = command(findExecutable(), output);
			Path root = Path.of(session.getExecutionRootDirectory());
			if (addWindowsIncludes != null && !addWindowsIncludes.isBlank()) {
				add(command, "--include-dir", IncludeDiscovery.windows(session, addWindowsIncludes, windowsArchitecture,
						root, environment, timeoutSeconds, getLog()::warn));
			}
			for (IncludeProvider provider : includeProviders) {
				add(command, "--include-dir", IncludeDiscovery.query(session, provider.command(), root, environment,
						provider.environmentVariable(), provider.separator(), timeoutSeconds, getLog()::warn));
			}
			command.addAll(arguments);
			command.addAll(headers);
			String rawOutput = argumentValue(arguments, "--output", null);
			if (rawOutput != null) {
				output = directory.resolve(rawOutput).normalize();
			}
			String rawPackage = argumentValue(arguments, "--target-package", "-t");
			String generatedPackage = rawPackage == null ? targetPackage : rawPackage;
			getLog().info("Running jextract: " + command.getFirst());
			Commands.Output messages = Commands.run(command, directory, environment, timeoutSeconds);
			if (!messages.stdout().isBlank()) {
				getLog().info(messages.stdout().stripTrailing());
			}
			if (!messages.stderr().isBlank()) {
				getLog().warn(messages.stderr().stripTrailing());
			}
			if (dumpIncludes != null || arguments.stream().anyMatch(
					argument -> Set.of("--help", "-h", "-?", "--version", "--dump-includes").contains(argument)
					|| argument.startsWith("--dump-includes="))) {
				return;
			}
			if (!Files.isDirectory(output)) {
				throw new IOException("jextract did not create outputDirectory: " + output);
			}
			GeneratedSources sources = new GeneratedSources(output, useTabs, indentationSize);
			List<String> inline = typeDefs.stream().filter(TypeDef::isInline)
					.map(type -> type.qualifiedName(generatedPackage)).toList();
			if (!inline.isEmpty()) {
				TypedefInliner.Result result = new TypedefInliner(sources, inline).inline();
				result.renames().forEach(name -> getLog().info("Inlined " + name));
			}
			sources.enhance(accessorStyle);
			project.addCompileSourceRoot(output.toString());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new MojoExecutionException("jextract interrupted", e);
		} catch (IOException | IllegalArgumentException | IllegalStateException e) {
			throw new MojoExecutionException("Cannot generate jextract bindings: " + e.getMessage(), e);
		}
	}

	List<String> command(String tool, Path output) {
		List<String> command = new ArrayList<>(List.of(tool, "--output", output.toString()));
		add(command, "--target-package", targetPackage);
		add(command, "--header-class-name", headerClassName);
		add(command, "--symbols-class-name", symbolsClassName);
		add(command, "--dump-includes", dumpIncludes);
		add(command, "--include-dir", includeDirectories);
		add(command, "--define-macro", defineMacros);
		add(command, "--library", libraries);
		add(command, "-F", frameworkDirectories);
		add(command, "--framework", frameworks);
		add(command, "--include-function", functions);
		add(command, "--include-constant", constants);
		add(command, "--include-struct", structs);
		add(command, "--include-union", unions);
		add(command, "--include-var", variables);
		add(command, "--include-typedef", typeDefs.stream().map(TypeDef::getName).toList());
		if (useSystemLoadLibrary) {
			command.add("--use-system-load-library");
		}
		if (copyComments) {
			command.add("--copy-comments");
		}
		return command;
	}

	private String findExecutable() throws IOException {
		if (executable != null && !executable.isBlank()) {
			Path path = Path.of(executable);
			return path.isAbsolute() || path.getParent() == null ? executable
					: project.getBasedir().toPath().resolve(path).toString();
		}
		for (String type : List.of("jextract", "jdk")) {
			List<Toolchain> candidates = new ArrayList<>();
			Toolchain selected = toolchainManager.getToolchainFromBuildContext(type, session);
			if (selected != null && toolchain.isEmpty()) {
				candidates.add(selected);
			}
			candidates.addAll(toolchainManager.getToolchains(session, type, toolchain));
			for (Toolchain candidate : candidates) {
				String tool = candidate.findTool("jextract");
				if (tool == null && System.getProperty("os.name").startsWith("Windows")) {
					tool = candidate.findTool("jextract.bat");
				}
				if (tool != null && Files.isRegularFile(Path.of(tool))) {
					return tool;
				}
			}
		}
		if (!toolchain.isEmpty()) {
			throw new IOException("No matching Maven toolchain provides jextract: " + toolchain);
		}
		return System.getProperty("os.name").startsWith("Windows") ? "jextract.bat" : "jextract";
	}

	private static void add(List<String> command, String option, List<String> values) {
		values.forEach(value -> add(command, option, value));
	}

	private static String argumentValue(List<String> arguments, String option, String shortOption) {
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
}
