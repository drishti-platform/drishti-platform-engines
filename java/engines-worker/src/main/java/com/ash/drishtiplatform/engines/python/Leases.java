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

import com.ash.drishtiplatform.api.engine.MappedInput;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A file the worker reads in place, as the wire says it: the real path and the identity (device, inode, size, modification time) the worker
 * checks against the file it opens. The worker hides the path from the engine's code.
 */
public final class Leases {

    private Leases() {
    }

    /** The lease of {@code input}'s file; a file that is missing or not a plain file is refused ({@code IOException}). */
    public static Map<String, Object> of(MappedInput input) throws IOException {
        Path real = input.file().toRealPath();
        BasicFileAttributes a = Files.readAttributes(real, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!a.isRegularFile()) {
            throw new IOException(real.getFileName() + " is not a regular file");
        }
        long dev = 0;
        long ino = 0;
        long size = a.size();
        FileTime modified = a.lastModifiedTime();
        if (real.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            Map<String, Object> u = Files.readAttributes(real, "unix:dev,ino,size,lastModifiedTime", LinkOption.NOFOLLOW_LINKS);
            dev = ((Number) u.get("dev")).longValue();
            ino = ((Number) u.get("ino")).longValue();
            size = ((Number) u.get("size")).longValue();
            modified = (FileTime) u.get("lastModifiedTime");
        }
        Instant t = modified.toInstant();
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("kind", input.kind().name());
        l.put("path", real.toString());
        l.put("offset", input.offset());
        l.put("rows", input.rows());
        l.put("width", input.width());
        l.put("from", input.from());
        l.put("to", input.to());
        l.put("index", null);                                  // the host leases whole files and ranges, never a row index
        l.put("whole", true);
        l.put("dev", dev);
        l.put("ino", ino);
        l.put("size", size);
        l.put("mtime_ns", t.getEpochSecond() * 1_000_000_000L + t.getNano());
        if (!input.fields().isEmpty()) {
            l.put("fields", input.fields());
            if (!input.constants().isEmpty()) {
                l.put("constants", input.constants());
            }
        }
        return l;
    }
}
