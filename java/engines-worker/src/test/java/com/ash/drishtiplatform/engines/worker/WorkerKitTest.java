/*
 * Drishti Engines · first-party engines by contract.
 *
 * Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>.
 * All rights reserved.
 *
 * PROPRIETARY AND CONFIDENTIAL.
 *
 * This file is the confidential and proprietary property of Ashutosh Sinha.
 * Unauthorised copying, use, modification, distribution or disclosure of this
 * file, via any medium, is strictly prohibited except with the express prior
 * written permission of the copyright holder.
 *
 * See the LICENSE file in the root of this repository for the full terms.
 */
package com.ash.drishtiplatform.engines.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.ash.drishtiplatform.api.engine.tck.KitRun;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * THE WORKER CONFORMANCE. The test engine is packaged as an engine JAR exactly as a module's engine is (the shell's classes, one generated class, the
 * descriptor, the author's package under {@code engine-code/}, the worker package) and the engine kit runs its cases ({@code tck/cases/tests-engine}):
 * the same cases a worker of another kind must pass, because they speak only wire-1 frames (a JSON header and table files). The kit runs each case twice
 * (determinism) and its laws (order, shards, cancel).
 */
class WorkerKitTest {

    private static void add(JarOutputStream jar, String name, byte[] bytes) throws IOException {
        jar.putNextEntry(new JarEntry(name));
        jar.write(bytes);
        jar.closeEntry();
    }

    private static void tree(JarOutputStream jar, Path root, String prefix, java.util.Set<String> seen) throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                String name = prefix + root.relativize(p).toString().replace('\\', '/');
                if (seen.add(name)) {
                    add(jar, name, Files.readAllBytes(p));
                }
            }
        }
    }

    @Test
    void theTestEngineAsAnEngineJarPassesTheKit() throws Exception {
        Path out = Path.of("target", "kit-worker");
        Files.createDirectories(out);
        Path jar = out.resolve("tests-engine.jar");
        java.util.Set<String> seen = new java.util.HashSet<>();
        try (OutputStream o = Files.newOutputStream(jar); JarOutputStream j = new JarOutputStream(o)) {
            add(j, "META-INF/services/com.ash.drishtiplatform.api.engine.Engine", "com.ash.drishtiplatform.engines.worker.TestsEngine\n".getBytes());
            add(j, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nEngine-Api: 0.1.12\n".getBytes());
            Path classes = Path.of("target", "classes");
            tree(j, classes, "", seen);
            Path tests = Path.of("target", "test-classes");
            add(j, "com/ash/drishtiplatform/engines/worker/TestsEngine.class", Files.readAllBytes(tests.resolve("com/ash/drishtiplatform/engines/worker/TestsEngine.class")));
            add(j, "META-INF/drishti-engine/tests-engine.engine.yaml", Files.readAllBytes(tests.resolve("META-INF/drishti-engine/tests-engine.engine.yaml")));
            tree(j, tests.resolve("engine-code"), "engine-code/", seen);
            tree(j, tests.resolve("engine-python-worker"), "engine-python-worker/", seen);
        }
        List<KitRun.Report> reports = KitRun.jar(jar, new KitRun.Settings(Path.of("tck", "cases"), out.resolve("report"), null, null));
        assertThat(reports).extracting(KitRun.Report::engine).containsExactly("tests-engine");
        assertThat(reports.get(0).failures()).isEmpty();
    }
}
