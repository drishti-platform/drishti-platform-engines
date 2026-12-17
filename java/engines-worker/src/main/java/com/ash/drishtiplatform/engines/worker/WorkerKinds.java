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

import com.ash.drishtiplatform.api.engine.WorkerSpec;
import com.ash.drishtiplatform.api.engine.Workers;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * THE one table of worker kinds: the only place in this module that names a language. A descriptor's {@code worker: <kind>:<entry>} is read
 * here ({@link #resolve}); everything else in the shell speaks of "a worker", frames and table files. A new kind (a Rust worker, later) is one row
 * here, one {@link WorkerSpec.Kind} in the engine API, and a frame loop that passes the same conformance cases; the shell is not redesigned.
 * {@code WorkerKindsGuardTest} fails on a language name anywhere else in the module's string literals.
 *
 * @param key the kind's name in the descriptor ({@code worker: <key>:...})
 * @param label the kind's name in words ("Python")
 * @param spec the engine API's kind of worker set
 * @param offer what the host's seam offers when it can run this kind ({@link Workers#offers()})
 * @param module the worker's own start-up entry
 * @param resources the folder of the JAR that holds the worker package, and its index file name
 * @param marker the folder name that shows the package is laid out
 * @param defaultEntry the entry a pool serves when none is named (the kind's own built-in engine)
 * @param warmRecycleDefault the requests a warm worker serves before it is replaced when the default entry is served
 * @param strictPool the name of the pool that runs people's own code: strict unless its entry says otherwise
 * @param interpreterWords the sentence part when the host found no runtime for the kind
 */
public record WorkerKinds(String key, String label, WorkerSpec.Kind spec, String offer, String module, String resources, String marker, String defaultEntry,
        int warmRecycleDefault, String strictPool, String interpreterWords) {

    /** The python worker's row. */
    public static final WorkerKinds PYTHON = new WorkerKinds("python", "Python", WorkerSpec.Kind.PYTHON, Workers.PYTHON, "drishti_engine_python.worker",
            "engine-python-worker/", "drishti_engine_python", "drishti_engine_python.engine:PythonEngine", 1, "python",
            "the host found no Python interpreter it accepts (set the host's Python interpreter to a Python 3.10 or later)");

    /** The kind a pool is made for when the caller names none: today's only one. */
    public static final WorkerKinds DEFAULT = PYTHON;

    private static final Map<String, WorkerKinds> ALL = new LinkedHashMap<>(Map.of(PYTHON.key(), PYTHON));

    /** The index file of a worker package, one relative file name a line. */
    public static final String INDEX = "index.txt";

    /** The kind named {@code key}, or an {@link IllegalArgumentException} in words that names the key and the kinds there are. */
    public static WorkerKinds of(String key) {
        WorkerKinds k = ALL.get(key);
        if (k == null) {
            throw new IllegalArgumentException("'" + key + "' is not a kind of worker this build runs (worker kinds: " + String.join(", ", ALL.keySet()) + ")");
        }
        return k;
    }

    /** What a descriptor's {@code worker:} value says: the kind and the worker engine's entry ({@code module:Class}). */
    public record Entry(WorkerKinds kind, String entry) {}

    /**
     * Reads {@code worker: <kind>:<module>:<Class>} (the descriptor's value). An unknown kind is refused in words with the key
     * ({@code worker}); a value without an entry is refused too.
     */
    public static Entry resolve(String worker) {
        if (worker == null || worker.isBlank()) {
            throw new IllegalArgumentException("the descriptor names no worker (worker: <kind>:<module>:<Class>)");
        }
        int i = worker.indexOf(':');
        if (i <= 0 || i == worker.length() - 1) {
            throw new IllegalArgumentException("worker: '" + worker + "' is not <kind>:<module>:<Class>");
        }
        String entry = worker.substring(i + 1);
        if (!entry.matches("[A-Za-z_][A-Za-z0-9_.]*:[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("worker: '" + worker + "' has no entry written <module>:<Class>");
        }
        try {
            return new Entry(of(worker.substring(0, i)), entry);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("worker: " + e.getMessage());
        }
    }
}
