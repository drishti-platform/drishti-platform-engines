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
 * to {@code <work>/sdk/<digest>/}: the folder is read-only, and one already there is read and compared before it is used again. Workers find it on their code path. Nothing is written to the machine's temporary folder, nothing is fetched.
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

    /** Lays the package listed by {@code resources + index.txt}; {@code marker} is a folder name it holds, or null. */
    public static Path install(Path sdkRoot, ClassLoader from, String resources, String marker) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (String f : files(from, resources)) {
            try (InputStream in = from.getResourceAsStream(resources + f)) {
                if (in == null) {
                    throw new IllegalStateException("the file " + f + " is missing from the engine's JAR");
                }
                files.put(f, in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        if (marker != null && files.keySet().stream().noneMatch(f -> f.startsWith(marker + "/"))) {
            throw new IllegalStateException("the package holds no " + marker);
        }
        return install(sdkRoot, files);
    }

    /**
     * Lays {@code files} (path to bytes) under {@code sdkRoot/<SHA-384 of them all>/}, read-only, and returns that folder. A folder already there (a run that
     * was killed leaves it) is used only when it holds exactly these files, byte for byte; otherwise it is removed and written again.
     */
    public static Path install(Path sdkRoot, Map<String, byte[]> files) {
        StringBuilder all = new StringBuilder();
        new java.util.TreeMap<>(files).forEach((f, b) -> all.append(f.length()).append(':').append(f).append(':').append(Canonical.sha384(b)).append('\n'));
        Path dir = sdkRoot.resolve(Canonical.sha384(all.toString()));
        try {
            if (Files.exists(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                if (holds(dir, files)) {
                    return dir;
                }
                Folders.delete(dir);
            }
            Files.createDirectories(sdkRoot);
            Path tmp = Files.createDirectory(sdkRoot.resolve("extracting-" + java.util.UUID.randomUUID()));
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                Path p = tmp.resolve(e.getKey()).normalize();
                if (!p.startsWith(tmp)) {
                    throw new IOException("the file name " + e.getKey() + " leaves the package's folder");
                }
                Files.createDirectories(p.getParent());
                Files.write(p, e.getValue());
            }
            try {
                Files.move(tmp, dir, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException raced) {
                Folders.delete(tmp);                                       // another thread or node laid it first
                if (!holds(dir, files)) {
                    throw raced;
                }
            }
            Folders.readOnly(dir);
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException("could not extract the worker package under " + sdkRoot, e);
        }
    }

    /** True when {@code dir} holds exactly {@code files}, each with its bytes, and no link. */
    private static boolean holds(Path dir, Map<String, byte[]> files) throws IOException {
        if (!Files.isDirectory(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        int found = 0;
        try (java.util.stream.Stream<Path> s = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                if (Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                byte[] want = files.get(dir.relativize(p).toString().replace(p.getFileSystem().getSeparator(), "/"));
                if (want == null || !Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS) || Files.size(p) != want.length
                        || !java.util.Arrays.equals(want, Files.readAllBytes(p))) {
                    return false;
                }
                found++;
            }
        }
        return found == files.size();
    }
}
