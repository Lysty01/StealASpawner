package com.stealaspawner;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the dependencies between the top-level packages of the plugin, read from the source files:
 * the allowed directions documented in docs/ARCHITECTURE.md, and no cycle.
 */
class PackageDependencyTest {

    private static final Path SOURCES = Path.of("src", "main", "java", "com", "stealaspawner");
    private static final Pattern IMPORT = Pattern.compile("^import (?:static )?com\\.stealaspawner\\.([a-z]+)\\.", Pattern.MULTILINE);

    /** Allowed dependencies of each package (the root package, the composition root, may use everything). */
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "logging", Set.of(),
            "core", Set.of("logging"),
            "config", Set.of("logging"),
            "database", Set.of("config", "core", "logging"),
            "command", Set.of("config", "core", "database", "logging"));

    private static Map<String, Set<String>> actualDependencies() throws IOException {
        Map<String, Set<String>> graph = new HashMap<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Path relative = SOURCES.relativize(file);
                if (relative.getNameCount() < 2) {
                    continue; // root package (composition root)
                }
                String from = relative.getName(0).toString();
                Matcher matcher = IMPORT.matcher(Files.readString(file));
                while (matcher.find()) {
                    String to = matcher.group(1);
                    if (!to.equals(from)) {
                        graph.computeIfAbsent(from, k -> new HashSet<>()).add(to);
                    }
                }
            }
        }
        return graph;
    }

    @Test
    void packagesOnlyDependOnAllowedPackages() throws IOException {
        List<String> violations = new ArrayList<>();
        actualDependencies().forEach((from, targets) -> targets.forEach(to -> {
            if (!ALLOWED.getOrDefault(from, Set.of()).contains(to)) {
                violations.add(from + " -> " + to);
            }
        }));

        assertEquals(List.of(), violations, "undocumented package dependencies");
    }

    @Test
    void thereIsNoDependencyCycle() throws IOException {
        Map<String, Set<String>> graph = actualDependencies();
        for (String start : graph.keySet()) {
            assertTrue(!reaches(graph, start, start, new HashSet<>()), "dependency cycle through package '" + start + "'");
        }
    }

    @Test
    void everyPackageIsDeclared() throws IOException {
        try (Stream<Path> dirs = Files.list(SOURCES)) {
            Set<String> packages = new HashSet<>(dirs.filter(Files::isDirectory).map(d -> d.getFileName().toString()).toList());
            assertEquals(ALLOWED.keySet(), packages, "a new package must be added to ALLOWED and to docs/ARCHITECTURE.md");
        }
    }

    private static boolean reaches(Map<String, Set<String>> graph, String node, String target, Set<String> visited) {
        for (String next : graph.getOrDefault(node, Set.of())) {
            if (next.equals(target)) {
                return true;
            }
            if (visited.add(next) && reaches(graph, next, target, visited)) {
                return true;
            }
        }
        return false;
    }
}
