/*
 * Copyright (c) 2026 Eclipse contributors.
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.platform.pruner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.eclipse.tycho.model.project.EclipseProject;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

record ProjectSources(List<Path> roots, List<Path> targets) {
	static ProjectSources resolve(Path base, List<Path> sourceRoots, Path target) throws IOException {
		base = base.toRealPath();
		Path selected = absolute(base, target);
		List<Path> logicalRoots = new ArrayList<>();
		for (Path root : sourceRoots) {
			logicalRoots.add(absolute(base, root));
		}
		Path description = base.resolve(".project");
		List<Path> links = Files.exists(description) ? linkedPaths(description) : List.of();
		EclipseProject project = Files.exists(description) ? EclipseProject.parse(description) : null;
		List<Path> roots = resolve(logicalRoots, links, project);
		List<Path> targets;
		if (!selected.equals(base) && selected.startsWith(base)
				&& logicalRoots.stream().anyMatch(selected::startsWith)) {
			targets = resolve(List.of(selected), links, project);
		} else {
			if (selected.equals(base)) {
				throw new IOException("sourceFolder must be within a declared source root: " + selected);
			}
			if (!Files.isDirectory(selected)) {
				throw new IOException("sourceFolder is not a directory: " + selected);
			}
			Path physical = realSourcePath(selected);
			if (roots.stream().noneMatch(physical::startsWith)) {
				throw new IOException("sourceFolder must be within a declared source root: " + selected);
			}
			var logicalTargets = new LinkedHashSet<Path>();
			List<Path> mappings = new ArrayList<>(logicalRoots);
			mappings.addAll(links);
			for (Path logical : mappings) {
				if (logicalRoots.stream().noneMatch(logical::startsWith)) {
					continue;
				}
				Path location = resourcePath(project, logical);
				if (Files.isDirectory(location)) {
					Path real = realSourcePath(location);
					if (physical.startsWith(real)) {
						logicalTargets.add(logical.resolve(real.relativize(physical)));
					}
				}
			}
			if (logicalTargets.isEmpty()) {
				throw new IOException("Cannot map sourceFolder to a declared source root: " + selected);
			}
			targets = resolve(List.copyOf(logicalTargets), links, project);
		}
		return new ProjectSources(roots, targets);
	}

	private static Path absolute(Path base, Path path) {
		return (path.isAbsolute() ? path : base.resolve(path)).toAbsolutePath().normalize();
	}

	private static List<Path> resolve(List<Path> folders, List<Path> links, EclipseProject project) throws IOException {
		var result = new LinkedHashSet<Path>();
		for (Path folder : folders) {
			Path resolved = resourcePath(project, folder);
			boolean found = Files.isDirectory(resolved);
			if (found) {
				result.add(realSourcePath(resolved));
			}
			for (Path link : links) {
				if (link.startsWith(folder) && !link.equals(folder)) {
					Path physical = resourcePath(project, link);
					if (!Files.exists(physical)) {
						throw new IOException("Linked resource does not exist: " + link + " -> " + physical);
					}
					if (Files.isDirectory(link) && !link.toRealPath().equals(physical.toRealPath())) {
						throw new IOException("Linked folder shadows an existing directory: " + link);
					}
					if (Files.isDirectory(physical) || physical.toString().endsWith(".java")) {
						result.add(realSourcePath(physical));
					}
					found = true;
				}
			}
			if (!found) {
				throw new IOException("Source folder does not exist: " + folder + " -> " + resolved);
			}
		}
		return result.stream()
				.filter(path -> result.stream().noneMatch(other -> !other.equals(path) && path.startsWith(other)))
				.toList();
	}

	private static Path resourcePath(EclipseProject project, Path logical) throws IOException {
		Path resolved = project == null ? logical : project.getFile(logical);
		if (resolved == null) {
			throw new IOException("Cannot resolve linked resource: " + logical);
		}
		return resolved;
	}

	private static Path realSourcePath(Path path) throws IOException {
		if (Files.isSymbolicLink(path)) {
			throw new IOException("Symbolic source resources are not supported: " + path);
		}
		return path.toRealPath();
	}

	private static List<Path> linkedPaths(Path description) throws IOException {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
			var document = factory.newDocumentBuilder().parse(description.toFile());
			if (!document.getDocumentElement().getTagName().equals("projectDescription")) {
				throw new IOException("Not an Eclipse project description: " + description);
			}
			var links = document.getElementsByTagName("link");
			List<Path> result = new ArrayList<>();
			for (int i = 0; i < links.getLength(); i++) {
				Element link = (Element) links.item(i);
				var names = link.getElementsByTagName("name");
				if (names.getLength() != 1 || names.item(0).getTextContent().isBlank()) {
					throw new IOException("Linked resource has no unique name in " + description);
				}
				var types = link.getElementsByTagName("type");
				if (types.getLength() != 1 || !List.of("1", "2").contains(types.item(0).getTextContent().strip())) {
					throw new IOException("Unsupported linked resource type in " + description);
				}
				var locations = link.getElementsByTagName("location");
				var uris = link.getElementsByTagName("locationURI");
				if (locations.getLength() + uris.getLength() != 1
						|| (locations.getLength() == 1 ? locations.item(0) : uris.item(0)).getTextContent().isBlank()) {
					throw new IOException("Linked resource has no unique location in " + description);
				}
				Path name = Path.of(names.item(0).getTextContent().strip());
				Path logical = description.getParent().resolve(name).normalize();
				if (name.isAbsolute() || !logical.startsWith(description.getParent())
						|| logical.equals(description.getParent())) {
					throw new IOException("Invalid linked resource name: " + name);
				}
				if (result.contains(logical)) {
					throw new IOException("Duplicate linked resource name: " + name);
				}
				result.add(logical);
			}
			return result;
		} catch (ParserConfigurationException | SAXException e) {
			throw new IOException("Cannot read linked resources from " + description, e);
		}
	}
}
