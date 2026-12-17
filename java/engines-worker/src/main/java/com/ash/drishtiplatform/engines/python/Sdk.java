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
package com.ash.drishtiplatform.engines.python;

import com.ash.drishtiplatform.api.engine.text.Canonical;
import com.ash.drishtiplatform.engines.worker.WorkerKinds;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The worker package (the kind's own, see {@link WorkerKinds}) or an engine author's package, carried in the engine JAR's resources and extracted
 * to {@code <work>/sdk/<hash>/}, once per content: the same package is reused, a new one gets a new folder, and the folder is made
 * read-only. Workers find it on their code path. Nothing is written to the machine's temporary folder, nothing is fetched.
 */
public final class Sdk {

    /** The index of the package's files: one per line, relative to {@value #RESOURCES}, the one list both hosts read (python/worker/src/index.txt). */
    static final String INDEX = WorkerKinds.INDEX;

    static final String RESOURCES = WorkerKinds.DEFAULT.resources();

    private Sdk() {
    }

    /** The package's files, read from the index in the resource folder. */
    static List<String> files(ClassLoader from) {
        return files(from, RESOURCES);
    }

    /** The files of the package whose index is {@code resources + index.txt}. */
    public static List<String> files(ClassLoader from, String resources) {
        try (InputStream in = from.getResourceAsStream(resources + INDEX)) {
            if (in == null) {
                throw new IllegalStateException("the package's index " + resources + INDEX + " is missing from the engine's JAR");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Extracts the package under {@code sdkRoot} (if not there yet) and returns the folder to put on the module path. */
    static Path install(Path sdkRoot, ClassLoader from) {
        return install(sdkRoot, from, RESOURCES, WorkerKinds.DEFAULT.marker());
    }

    /** Extracts the package listed by {@code resources + index.txt} (if not there yet); {@code marker} is a folder name it holds, or null. */
    public static Path install(Path sdkRoot, ClassLoader from, String resources, String marker) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        StringBuilder all = new StringBuilder();
        for (String f : files(from, resources)) {
            try (InputStream in = from.getResourceAsStream(resources + f)) {
                if (in == null) {
                    throw new IllegalStateException("the file " + f + " is missing from the engine's JAR");
                }
                byte[] b = in.readAllBytes();
                all.append(f).append(':').append(Canonical.sha384(b)).append('\n');
                files.put(f, b);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        String hash = Canonical.sha384(all.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
        Path dir = sdkRoot.resolve(hash);
        if (marker == null ? Files.isDirectory(dir) : Files.isDirectory(dir.resolve(marker))) {
            return dir;
        }
        try {
            Files.createDirectories(sdkRoot);
            Path tmp = Files.createDirectory(sdkRoot.resolve("extracting-" + java.util.UUID.randomUUID()));
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                Path p = tmp.resolve(e.getKey());
                Files.createDirectories(p.getParent());
                Files.write(p, e.getValue());
            }
            try {
                Files.move(tmp, dir, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException raced) {
                Folders.delete(tmp);                                       // another thread or node extracted it first
                if (!Files.isDirectory(dir)) {
                    throw raced;
                }
            }
            Folders.readOnly(dir);
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException("could not extract the worker package under " + sdkRoot, e);
        }
    }
}
