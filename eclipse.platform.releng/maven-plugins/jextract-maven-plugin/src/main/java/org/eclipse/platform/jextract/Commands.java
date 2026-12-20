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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

import org.apache.maven.plugin.logging.Log;

final class Commands {
	private Commands() {
	}

	static String run(List<String> command, Path directory, Log log, boolean captureOutput)
			throws IOException, InterruptedException {
		log.info("Running command: " + command);
		ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).inheritIO();
		if (captureOutput) {
			builder.redirectInput(ProcessBuilder.Redirect.PIPE).redirectOutput(ProcessBuilder.Redirect.PIPE);
		}
		Process process = builder.start();
		try {
			FutureTask<String> output = null;
			if (captureOutput) {
				process.getOutputStream().close();
				output = new FutureTask<>(() -> {
					try (var stream = process.getInputStream()) {
						return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
					}
				});
				Thread.startVirtualThread(output);
			}
			int exit = process.waitFor();
			String stdout = output == null ? "" : output.get();
			if (!stdout.isBlank()) {
				log.info(stdout.stripTrailing());
			}
			if (exit != 0) {
				throw new IOException("Command failed (" + exit + "): " + command.getFirst());
			}
			return stdout;
		} catch (ExecutionException e) {
			throw new IOException("Cannot read output from " + command.getFirst(), e.getCause());
		} finally {
			if (process.isAlive()) {
				process.descendants().forEach(ProcessHandle::destroyForcibly);
				process.destroyForcibly();
			}
		}
	}
}
