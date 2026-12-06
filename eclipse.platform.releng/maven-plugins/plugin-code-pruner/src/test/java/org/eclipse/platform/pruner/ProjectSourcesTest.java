/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectSourcesTest {
	@TempDir
	Path directory;

	private Path write(String relative, String text) throws IOException {
		Path file = directory.resolve(relative);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text);
		return file;
	}

	private SourcePruner.Plan plan(String target) throws IOException {
		Path base = directory.resolve("plugin");
		ProjectSources sources = ProjectSources.resolve(base, List.of(base.resolve("src"), base.resolve("vendor")),
				Path.of(target));
		return new SourcePruner(sources.roots(), sources.targets(), List.of(), StandardCharsets.UTF_8, "21", List.of(), false)
				.plan();
	}

	@Test
	void prunesLinkedTargetAndReadsLinkedCallersUsingProjectVariables() throws Exception {
		Path caller = write("callers/app/Main.java", """
				package app;
				import lib.Used;
				public class Main { public int run() { return Used.value(); } }
				""");
		Path used = write("shared sources/lib/Used.java", """
				package lib;
				public class Used {
				    public static int value() { return 42; }
				    private static int unused = 1;
				}
				""");
		Path dead = write("shared sources/lib/Dead.java", "package lib; class Dead {}");
		Path unrelated = write("unrelated/Untouched.java", "class Untouched {}");
		write("plugin/.project", """
				<projectDescription>
				  <name>plugin</name>
				  <variableList>
				    <variable><name>CALLERS</name><value>$%%7BPARENT-1-PROJECT_LOC%%7D/callers</value></variable>
				  </variableList>
				  <linkedResources>
				    <link><name>src</name><type>2</type><locationURI>CALLERS</locationURI></link>
				    <link><name>vendor</name><type>2</type><location>%s</location></link>
				  </linkedResources>
				</projectDescription>
				""".formatted(directory.resolve("shared sources")));
		String originalCaller = Files.readString(caller);
		SourcePruner.Plan plan = plan("vendor");
		SourcePruner.Plan physicalPlan = plan(directory.resolve("shared sources").toString());
		assertEquals(plan.changes(), physicalPlan.changes());
		assertTrue(Files.exists(dead), "A dry run must not change linked resources");
		assertTrue(plan.changes().containsKey(used.toRealPath()));
		assertTrue(plan.changes().containsKey(dead.toRealPath()));
		plan.apply();
		assertFalse(Files.exists(dead));
		assertFalse(Files.readString(used).contains("unused"));
		assertEquals(originalCaller, Files.readString(caller));
		assertTrue(Files.exists(unrelated));
		assertTrue(plan("vendor").changes().isEmpty());
	}

	@Test
	void resolvesSubfolderOfFileUriLinkWithoutModifyingOtherLinkedSources() throws Exception {
		write("plugin/src/app/Main.java", """
				package app;
				import lib.Used;
				public class Main { public int run() { return Used.value(); } }
				""");
		Path used = write("shared sources/lib/Used.java", """
				package lib;
				public class Used { public static int value() { return 42; } private int unused; }
				""");
		Path dead = write("shared sources/lib/Dead.java", "package lib; class Dead {}");
		Path other = write("shared sources/other/Other.java", "package other; class Other {}");
		write("plugin/.project", """
				<projectDescription>
				  <name>plugin</name>
				  <linkedResources>
				    <link><name>vendor</name><type>2</type><locationURI>%s</locationURI></link>
				  </linkedResources>
				</projectDescription>
				""".formatted(directory.resolve("shared sources").toUri()));
		SourcePruner.Plan logicalPlan = plan("vendor/lib");
		SourcePruner.Plan physicalPlan = plan(directory.resolve("shared sources/lib").toString());
		assertEquals(logicalPlan.changes(), physicalPlan.changes());
		physicalPlan.apply();
		assertFalse(Files.exists(dead));
		assertFalse(Files.readString(used).contains("unused"));
		assertTrue(Files.exists(other));
	}

	@Test
	void discoversNestedFolderAndFileLinksUnderVirtualSourceFolders() throws Exception {
		Files.createDirectories(directory.resolve("plugin/src"));
		Path caller = write("caller/Main.java", """
				package app;
				import lib.Used;
				public class Main { public int run() { return Used.value(); } }
				""");
		Path used = write("generated/lib/Used.java", """
				package lib;
				public class Used { public static int value() { return 42; } private int unused; }
				""");
		Path dead = write("single/Dead.java", "package lib; class Dead {}");
		write("plugin/.project", """
				<projectDescription>
				  <name>plugin</name>
				  <linkedResources>
				    <link><name>src/app/Main.java</name><type>1</type><location>%s</location></link>
				    <link><name>vendor/generated</name><type>2</type>
				      <locationURI>PARENT-1-PROJECT_LOC/generated</locationURI></link>
				    <link><name>vendor/single/Dead.java</name><type>1</type><location>%s</location></link>
				  </linkedResources>
				</projectDescription>
				""".formatted(caller, dead));
		plan("vendor").apply();
		assertFalse(Files.exists(dead));
		assertFalse(Files.readString(used).contains("unused"));
		assertTrue(Files.exists(caller));
	}

	@Test
	void supportsProjectsWithoutEclipseMetadata() throws Exception {
		write("plugin/src/app/Main.java", "package app; class Main {}");
		Path dead = write("plugin/vendor/lib/Dead.java", "package lib; class Dead {}");
		plan("vendor").apply();
		assertFalse(Files.exists(dead));
	}

	@Test
	void rejectsProjectDescriptionsWithExternalEntitiesBeforeModifyingSources() throws Exception {
		write("plugin/src/app/Main.java", "package app; class Main {}");
		Path dead = write("plugin/vendor/lib/Dead.java", "package lib; class Dead {}");
		write("plugin/.project", """
				<!DOCTYPE projectDescription [<!ENTITY external SYSTEM "file:///does-not-exist">]>
				<projectDescription><name>&external;</name></projectDescription>
				""");
		assertThrows(IOException.class, () -> plan("vendor"));
		assertTrue(Files.exists(dead));
	}

	@Test
	void resolvesPhysicalTargetWithNestedLinkedResources() throws Exception {
		write("plugin/src/app/Main.java", """
				package app;
				import lib.Used;
				public class Main { public int run() { return Used.value(); } }
				""");
		Path used = write("external/lib/Used.java", """
				package lib;
				public class Used { public static int value() { return 1; } private int unused; }
				""");
		Path linked = write("other/Dead.java", "package lib; class Dead {}");
		write("plugin/.project", """
				<projectDescription>
				  <name>plugin</name>
				  <linkedResources>
				    <link><name>vendor/lib/Dead.java</name><type>1</type><location>%s</location></link>
				    <link><name>vendor</name><type>2</type>
				      <locationURI>PARENT-1-PROJECT_LOC/external</locationURI></link>
				  </linkedResources>
				</projectDescription>
				""".formatted(linked));
		plan(directory.resolve("external/lib").toString()).apply();
		assertFalse(Files.exists(linked));
		assertFalse(Files.readString(used).contains("unused"));
	}

	@Test
	void acceptsPhysicalPathInsideProjectForLinkedRoot() throws Exception {
		write("plugin/src/app/Main.java", "package app; class Main {}");
		Path dead = write("plugin/shared/lib/Dead.java", "package lib; class Dead {}");
		write("plugin/.project", """
				<projectDescription>
				  <name>plugin</name>
				  <linkedResources>
				    <link><name>vendor</name><type>2</type><locationURI>PROJECT_LOC/shared</locationURI></link>
				  </linkedResources>
				</projectDescription>
				""");
		plan(directory.resolve("plugin/shared/lib").toString()).apply();
		assertFalse(Files.exists(dead));
	}

	@Test
	void rejectsMissingLinksAndTargetsOutsideDeclaredProjectRoots() throws Exception {
		write("plugin/src/app/Main.java", "package app; class Main {}");
		Path outside = write("outside/Dead.java", "class Dead {}");
		write("plugin/.project", """
				<projectDescription>
				  <name>plugin</name>
				  <linkedResources>
				    <link><name>vendor</name><type>2</type>
				      <locationURI>PARENT-1-PROJECT_LOC/missing</locationURI></link>
				  </linkedResources>
				</projectDescription>
				""");
		assertThrows(IOException.class, () -> plan("vendor"));
		assertThrows(IOException.class, () -> plan("../outside"));
		assertThrows(IOException.class, () -> plan(directory.resolve("outside").toString()));
		assertTrue(Files.exists(outside));
	}
}
