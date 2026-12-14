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
package com.ash.drishtiplatform.engines.python;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The worker package's index is the one list of its files, and the extraction is the same folder every time. */
class SdkTest {

    private static final Path SOURCES = Path.of("..", "worker", "src");

    @Test
    void theIndexIsTheSortedPythonFilesOfTheSources() throws IOException {
        List<String> found;
        try (Stream<Path> s = Files.walk(SOURCES.resolve("drishti_engine_python"))) {
            found = s.filter(p -> p.toString().endsWith(".py") && !p.toString().contains("__pycache__"))
                    .map(p -> SOURCES.relativize(p).toString().replace('\\', '/')).sorted().toList();
        }
        assertEquals(found, Sdk.files(SdkTest.class.getClassLoader()), "python/worker/src/index.txt lists every file of the package, sorted");
    }

    @Test
    void anInstallTwiceGivesTheSameFolderWithEveryFile() throws IOException {
        Path work = Files.createTempDirectory(Files.createDirectories(Path.of("target", "sdk-test")), "work");
        ClassLoader cl = SdkTest.class.getClassLoader();
        try {
            Path first = Sdk.install(work.resolve("sdk"), cl);
            Path second = Sdk.install(work.resolve("sdk"), cl);
            assertEquals(first, second);
            for (String f : Sdk.files(cl)) {
                assertTrue(Files.isRegularFile(first.resolve(f)), f);
            }
        } finally {
            Folders.delete(work);
        }
    }
}
