/*
 * Drishti Engines · the first-party platform engines.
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
package com.ash.drishtiplatform.engines.guards;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The name of every {@code META-INF/services} file in the main and test resources of this repository is the name of a real interface or
 * class: one a source of the repository declares, or one on the class path of this build. A name that does not resolve registers nothing,
 * and nothing says so (the wave-0 rename doubled {@code api} in such names and the providers silently never registered). Every provider line
 * of such a file must name a class too.
 */
class ServicesFileNamesResolveTest {

    /** The services files of the repository's resources: the file's path from the root. */
    static List<Path> serviceFiles() {
        List<Path> out = new ArrayList<>();
        for (Path p : Repo.files(Repo.ROOT, "")) {
            String rel = Repo.rel(p);
            int at = rel.indexOf("/META-INF/services/");
            if (at > 0 && (rel.contains("/src/main/resources/") || rel.contains("/src/test/resources/")) && rel.lastIndexOf('/') == at + "/META-INF/services".length()) {
                out.add(p);
            }
        }
        return out;
    }

    static Set<String> declared() {
        Set<String> names = new HashSet<>();
        for (Path p : Repo.files(Repo.ROOT, ".java")) {
            String rel = Repo.rel(p);
            for (String marker : List.of("/src/main/java/", "/src/test/java/")) {
                int at = rel.indexOf(marker);
                if (at >= 0) {
                    names.add(rel.substring(at + marker.length(), rel.length() - ".java".length()).replace('/', '.'));
                }
            }
        }
        return names;
    }

    static boolean resolves(String name, Set<String> declared) {
        if (declared.contains(name)) {
            return true;
        }
        try {
            Class.forName(name, false, ServicesFileNamesResolveTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    @Test
    void everyServicesFileIsNamedAfterARealType() throws java.io.IOException {
        List<Path> files = serviceFiles();
        assertTrue(!files.isEmpty(), "the services files are found");
        Set<String> declared = declared();
        List<String> out = new ArrayList<>();
        for (Path f : files) {
            String name = f.getFileName().toString();
            if (!resolves(name, declared)) {
                out.add(Repo.rel(f) + ": " + name + " is no class or interface (a doubled or stale package in the file name registers nothing, silently)");
            }
            for (String line : Files.readAllLines(f)) {
                String provider = line.contains("#") ? line.substring(0, line.indexOf('#')).trim() : line.trim();
                if (!provider.isEmpty() && !resolves(provider, declared)) {
                    out.add(Repo.rel(f) + ": the provider " + provider + " is no class");
                }
            }
        }
        assertEquals(List.of(), out);
    }

    @Test
    void theAnalyticsEngineIsRegisteredByTheEngineInterfaceItself() throws Exception {
        Path services = Repo.JAVA.resolve("engine-analytics/src/main/resources/META-INF/services/" + com.ash.drishtiplatform.api.engine.Engine.class.getName());
        assertTrue(Files.isRegularFile(services), "the file is named by the Engine interface's own name");
        assertEquals(List.of("com.ash.drishtiplatform.engines.analytics.AnalyticsEngine"), Files.readAllLines(services).stream().map(String::strip).filter(l -> !l.isEmpty()).toList());
    }

    @Test
    void theScanSeesAWrongName() {
        assertFalse(resolves("com.ash.drishtiplatform.api.kernel.api.vocabulary.DomainVocabulary", Set.of()));
        assertTrue(resolves("java.lang.Runnable", Set.of()));
        assertTrue(resolves("a.b.Declared", Set.of("a.b.Declared")));
    }
}
