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

import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.api.engine.EngineMeter;
import com.ash.drishtiplatform.api.engine.EngineContext;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.Inputs;
import com.ash.drishtiplatform.api.engine.MemoryBudget;
import com.ash.drishtiplatform.api.engine.Missing;
import com.ash.drishtiplatform.api.engine.Session;
import com.ash.drishtiplatform.api.engine.Snapshot;
import com.ash.drishtiplatform.engines.worker.WorkerEngine;
import com.ash.drishtiplatform.engines.worker.WorkerKinds;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The process binding of the {@code python} engine (specification 14.1): the engine's Java class ({@link PythonEngine} registers it in the
 * JAR). It starts no process itself (a JAR's scan forbids it): it asks the host's worker seam ({@code EngineContext.workers()}) for one
 * supervised set of worker processes a pool (the unnamed {@code default} pool from the engine's options, and each named pool of the
 * {@code pools} document). The binding owns its pools and its sessions.
 *
 * <p>The lifecycle rules, the meter, the failure words and the health are {@link EngineBase}'s: a binding extends it through the
 * constructor that takes the descriptor (one class serves every engine written in Python, so the descriptor is handed in, not read
 * beside the class). The binding's own work is in the hooks.
 */
public class PythonBinding extends WorkerEngine {

    /** The pool that runs the code people write: strict where the host has it. Without it in {@code pools}, the unnamed pool serves them. */
    static final String PEOPLE = WorkerKinds.PYTHON.strictPool();
    /** The unnamed pool: the engine's own options. */
    static final String DEFAULT = WorkerEngine.DEFAULT;

    /**
     * @param resources the loader the engine JAR's worker package is read from
     * @param node the node's name in logs (unused by the pool: the supervisor names its processes)
     */
    PythonBinding(Descriptor descriptor, String node, ClassLoader resources) {
        super(descriptor, resources, WorkerKinds.PYTHON, WorkerKinds.PYTHON.defaultEntry());
    }

    /**
     * A binding on the host's worker seam: its pools are made at start from the engine's options (the unnamed pool, then the named {@code pools}),
     * in the instance's work folder, and stopped at close.
     *
     * @param resources the loader the engine JAR's worker package is read from
     */
    public static PythonBinding owning(Descriptor descriptor, String node, ClassLoader resources) {
        return new PythonBinding(descriptor, node, resources);
    }

    /**
     * The pool the code people write runs in: the configured {@code python} pool (strict unless its configuration says otherwise, explicitly), else
     * an implicit strict pool made on first use with the unnamed pool's sizes. Never the unnamed (standard) pool. Null before start.
     */
    synchronized PythonPool peoplePool() throws EngineException {
        Map<String, PythonPool> made = pools();
        PythonPool p = made.get(PEOPLE);
        if (p != null || scratch() == null || settings().isEmpty()) {
            return p;
        }
        PoolSettings base = settings().get(DEFAULT);
        PoolSettings strict = PoolSettings.strictCopy(base);
        p = PythonPool.open(context().clock(), PEOPLE, strict, workers(), scratch(), codePath(), WorkerKinds.PYTHON);
        Map<String, PythonPool> next = new LinkedHashMap<>(made);
        next.put(PEOPLE, p);
        pools(Map.copyOf(next));
        return p;
    }

    /** A named pool, or null (for tests and Admin). */
    PythonPool pool(String name) {
        return pools().get(name);
    }

    @Override
    public Session session(Snapshot snapshot, Inputs inputs, Control control) throws EngineException {
        requireServing();
        return open(context(), meter(), snapshot, inputs, control);
    }

    /** A session on the pool: the caller has checked that the engine is serving. */
    Session open(EngineContext context, EngineMeter meter, Snapshot snapshot, Inputs inputs, Control control) throws EngineException {
        PythonPool p = peoplePool();
        if (p == null) {
            throw new EngineException("ENG-5020", Kind.REFUSED, "the python engine has no pool; no session opens");
        }
        InputTable t = inputs.table("code");
        if (!t.present()) {
            return new PythonSession(context, descriptor(), p, snapshot, inputs, meter, null, List.of(), null);
        }
        List<String> lacking = new ArrayList<>();
        for (String c : ApprovedCode.REQUIRED) {
            if (!t.columns().contains(c)) {
                lacking.add(c);
            }
        }
        if (!lacking.isEmpty()) {
            return new PythonSession(context, descriptor(), p, snapshot, inputs, meter, null, lacking, null);
        }
        MemoryBudget.Reservation hold = context.memory().reserve(65_536 + 4_096L * Math.max(t.rows(), 0), "code");
        try {
            return new PythonSession(context, descriptor(), p, snapshot, inputs, meter, ApprovedCode.read(t, control), List.of(), hold);
        } catch (EngineException | RuntimeException e) {
            hold.close();
            throw e;
        }
    }

    @Override
    public List<String> notes() {
        List<String> notes = new ArrayList<>();
        pools().values().forEach(p -> notes.addAll(p.notes()));
        return notes.isEmpty() ? List.of("python pool: not started") : notes;
    }

    /** A missing input of the code table, in words (for hosts that show it before any ask). */
    static Missing missingCode(Snapshot snapshot, List<String> columns, List<String> outputs) {
        return new Missing("code", "platform/code-item@1", snapshot, columns, outputs);
    }

    /** The pool's time budget, for a host's own timers. */
    Duration budget() {
        PythonPool p = pools().get(PEOPLE);
        return p == null ? Duration.ZERO : p.settings().timeout();
    }
}
