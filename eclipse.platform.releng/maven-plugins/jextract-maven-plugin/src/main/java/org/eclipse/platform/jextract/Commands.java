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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

final class Commands {
	record Output(String stdout, String stderr) {
	}

	private Commands() {
	}

	static Output run(List<String> command, Path directory) throws IOException, InterruptedException {
		Process process = new ProcessBuilder(command).directory(directory.toFile()).start();
		try {
			process.getOutputStream().close();
			var out = read(process.getInputStream());
			var err = read(process.getErrorStream());
			int exit = process.waitFor();
			String stdout = out.get();
			String stderr = err.get();
			if (exit != 0) {
				throw new IOException("Command failed (" + exit + "): " + command.getFirst() + "\n"
						+ String.join("\n", stdout.stripTrailing(), stderr.stripTrailing()).strip());
			}
			return new Output(stdout, stderr);
		} catch (ExecutionException e) {
			throw new IOException("Cannot read output from " + command.getFirst(), e.getCause());
		} finally {
			if (process.isAlive()) {
				process.descendants().forEach(ProcessHandle::destroyForcibly);
				process.destroyForcibly();
			}
		}
	}

	private static FutureTask<String> read(InputStream stream) {
		var task = new FutureTask<>(() -> {
			try (stream) {
				return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
			}
		});
		Thread.startVirtualThread(task);
		return task;
	}
}
