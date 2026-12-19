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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import org.apache.maven.execution.MavenSession;

final class IncludeDiscovery {
	private record Key(List<String> command, Path directory, Map<String, String> environment, String variable,
			String separator) {
	}

	private record Directories(List<String> paths) {
	}

	private IncludeDiscovery() {
	}

	static List<String> query(MavenSession session, List<String> command, Path directory,
			Map<String, String> environment, String variable, String separator, int timeout, Consumer<String> warning)
					throws IOException, InterruptedException {
		var data = session.getRepositorySession().getData();
		Key key = new Key(List.copyOf(command), directory, Map.copyOf(environment), variable, separator);
		synchronized (data) {
			if (data.get(key) instanceof Directories cached) {
				return cached.paths();
			}
			Commands.Output result = Commands.run(command, directory, environment, timeout);
			if (!result.stderr().isBlank()) {
				warning.accept(result.stderr().stripTrailing());
			}
			Set<String> paths = new LinkedHashSet<>();
			for (String line : result.stdout().lines().toList()) {
				if (variable != null) {
					if (!line.regionMatches(true, 0, variable + "=", 0, variable.length() + 1)) {
						continue;
					}
					line = line.substring(variable.length() + 1);
				}
				Arrays.stream(line.split(Pattern.quote(separator))).map(String::trim).filter(s -> !s.isEmpty())
				.forEach(paths::add);
			}
			if (paths.isEmpty()) {
				throw new IOException("Include provider returned no directories: " + command.getFirst());
			}
			List<String> directories = List.copyOf(paths);
			data.set(key, new Directories(directories));
			return directories;
		}
	}

	static List<String> windows(MavenSession session, String selection, String architecture, Path directory,
			Map<String, String> environment, int timeout, Consumer<String> warning)
					throws IOException, InterruptedException {
		if (!System.getProperty("os.name").startsWith("Windows")) {
			throw new IOException("add-windows-includes is only supported on Windows.");
		}
		if (!Set.of("x86", "x64", "amd64", "x86_amd64", "x86_arm", "x86_arm64", "amd64_x86", "amd64_arm", "amd64_arm64")
				.contains(architecture)) {
			throw new IllegalArgumentException("Unsupported vcvarsall architecture: " + architecture);
		}
		Path programFiles = Path.of(System.getenv().getOrDefault("ProgramFiles(x86)", "C:\\Program Files (x86)"));
		boolean ordered = selection.equals("oldest") || selection.equals("latest");
		if (!ordered && !selection.matches("[0-9]{4}/[A-Za-z0-9]+")) {
			throw new IllegalArgumentException("add-windows-includes must be oldest, latest, or e.g. 2022/Community.");
		}
		Path vswhere = programFiles.resolve("Microsoft Visual Studio/Installer/vswhere.exe");
		String[] release = selection.split("/");
		Integer major = ordered ? null : Map.of("2017", 15, "2019", 16, "2022", 17, "2026", 18).get(release[0]);
		if (ordered || major != null && Files.isRegularFile(vswhere)) {
			List<String> discovery = new ArrayList<>(List.of(vswhere.toString(), "-all", "-products",
					ordered ? "*" : "Microsoft.VisualStudio.Product." + release[1], "-requires",
							"Microsoft.VisualStudio.Component.VC.Tools.x86.x64", "-sort", "-property", "installationPath",
					"-utf8"));
			if (major != null) {
				discovery.addAll(List.of("-version", "[" + major + ".0," + (major + 1) + ".0)"));
			}
			// Cache discovery as well as vcvarsall; both are shared by all reactor
			// projects.
			List<String> installations = query(session, discovery, directory, environment, null, "\n", timeout,
					warning);
			Path installation = Path
					.of(selection.equals("oldest") ? installations.getLast() : installations.getFirst());
			return vcvars(session, installation, architecture, directory, environment, timeout, warning);
		}
		Path installation = Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"))
				.resolve("Microsoft Visual Studio").resolve(selection);
		if (!Files.isDirectory(installation)) {
			installation = programFiles.resolve("Microsoft Visual Studio").resolve(selection);
		}
		return vcvars(session, installation, architecture, directory, environment, timeout, warning);
	}

	private static List<String> vcvars(MavenSession session, Path installation, String architecture, Path directory,
			Map<String, String> environment, int timeout, Consumer<String> warning)
					throws IOException, InterruptedException {
		Path script = installation.resolve("VC/Auxiliary/Build/vcvarsall.bat");
		if (!Files.isRegularFile(script)) {
			throw new IOException("vcvarsall.bat not found: " + script);
		}
		String path = script.toString();
		if (path.contains("\"") || path.contains("%") || path.contains("!")) {
			throw new IOException("Unsupported characters in vcvarsall.bat path: " + script);
		}
		String command = "chcp 65001 >nul && call \"" + path + "\" " + architecture + " && set INCLUDE";
		return query(session, List.of("cmd.exe", "/d", "/s", "/c", command), directory, environment, "INCLUDE", ";",
				timeout, warning);
	}
}
