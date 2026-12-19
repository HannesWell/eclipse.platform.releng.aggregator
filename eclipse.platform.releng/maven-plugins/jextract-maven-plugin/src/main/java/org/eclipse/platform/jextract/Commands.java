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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class Commands {
	record Output(String stdout, String stderr) {
	}

	private Commands() {
	}

	static Output run(List<String> command, Path directory, Map<String, String> environment, int timeout)
			throws IOException, InterruptedException {
		if (timeout <= 0) {
			throw new IllegalArgumentException("timeoutSeconds must be positive.");
		}
		ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile());
		builder.environment().putAll(environment);
		Process process = builder.start();
		StringBuilder stdout = new StringBuilder(), stderr = new StringBuilder();
		IOException[] failures = new IOException[2];
		Thread outReader = read(process.getInputStream(), stdout, failures, 0);
		Thread errReader = read(process.getErrorStream(), stderr, failures, 1);
		try {
			if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
				throw new IOException("Command timed out after " + timeout + " seconds: " + command.getFirst());
			}
			outReader.join();
			errReader.join();
			for (IOException failure : failures) {
				if (failure != null) {
					throw failure;
				}
			}
			if (process.exitValue() != 0) {
				throw new IOException(
						"Command failed (" + process.exitValue() + "): " + command.getFirst() + "\n" + stdout + stderr);
			}
			return new Output(stdout.toString(), stderr.toString());
		} finally {
			if (process.isAlive()) {
				process.descendants().forEach(ProcessHandle::destroyForcibly);
				process.destroyForcibly();
			}
		}
	}

	private static Thread read(java.io.InputStream stream, StringBuilder output, IOException[] failures, int index) {
		return Thread.ofVirtual().start(() -> {
			try (var input = new java.io.BufferedReader(
					new java.io.InputStreamReader(stream, StandardCharsets.UTF_8))) {
				for (String line; (line = input.readLine()) != null;) {
					output.append(line).append('\n');
				}
			} catch (IOException e) {
				failures[index] = e;
			}
		});
	}
}
