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

import com.ash.drishtiplatform.api.engine.Answer;
import com.ash.drishtiplatform.api.engine.Answers;
import com.ash.drishtiplatform.api.engine.Finding;
import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.api.engine.EngineContext;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.EngineMeter;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.Inputs;
import com.ash.drishtiplatform.api.engine.Missing;
import com.ash.drishtiplatform.api.engine.Request;
import com.ash.drishtiplatform.api.engine.Session;
import com.ash.drishtiplatform.api.engine.Snapshot;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.engines.python.Codes;
import com.ash.drishtiplatform.engines.python.FrameFiles;
import com.ash.drishtiplatform.engines.python.Outputs;
import com.ash.drishtiplatform.engines.python.PoolException;
import com.ash.drishtiplatform.engines.python.PoolRequest;
import com.ash.drishtiplatform.engines.python.PoolResult;
import com.ash.drishtiplatform.engines.python.PoolSettings;
import com.ash.drishtiplatform.engines.python.PythonPool;
import com.ash.drishtiplatform.engines.python.Scratch;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A session of a worker engine: each asked output is one call of the output's name to the worker engine, with the output's inputs read as the caller
 * (the host has applied row rules and masks), handed over as table files under the request's scratch folder, and the answer read back as the output's
 * table (a table file the worker wrote, or its small rows). It holds no viewer's data after the call: the scratch folder goes with it.
 */
final class WorkerSession implements Session {

    private static final AtomicLong SEQ = new AtomicLong();

    private final EngineContext context;
    private final Descriptor descriptor;
    private final PythonPool pool;
    private final String entry;
    private final Snapshot snapshot;
    private final Inputs inputs;
    private final EngineMeter meter;
    private final Map<String, String> types;
    private volatile boolean closed;

    WorkerSession(EngineContext context, Descriptor descriptor, PythonPool pool, String entry, Snapshot snapshot, Inputs inputs, EngineMeter meter,
            Map<String, String> types) {
        this.context = context;
        this.descriptor = descriptor;
        this.pool = pool;
        this.entry = entry;
        this.snapshot = snapshot;
        this.inputs = inputs;
        this.meter = meter;
        this.types = types;
        meter.sessionOpened();
    }

    @Override
    public Snapshot snapshot() {
        return snapshot;
    }

    @Override
    public long memoryBytes() {
        return closed ? 0 : 65_536;
    }

    @Override
    public Answer ask(Request request, Control control) throws EngineException {
        return meter.measure(() -> compute(request, control), 0, 0);
    }

    private Answer compute(Request request, Control control) throws EngineException {
        List<Table> tables = new ArrayList<>();
        List<Missing> missing = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        for (String output : request.outputs()) {
            control.check();
            Descriptor.Output spec = descriptor.output(output);
            if (spec == null) {
                throw new EngineException(Codes.REQUEST, Kind.REFUSED, "the " + descriptor.id() + " engine has no output " + output);
            }
            long id = SEQ.incrementAndGet();
            try (Scratch scratch = Scratch.create(pool.scratchRoot(), request.id() + "." + output + "." + id)) {
                List<Missing> lacking = new ArrayList<>();
                Map<String, String> files = hand(spec, output, scratch, lacking, notes, control);
                if (!lacking.isEmpty()) {
                    missing.addAll(lacking);
                    continue;
                }
                PoolSettings s = pool.settings();
                Map<String, Object> params = new LinkedHashMap<>(request.params());
                PoolRequest pr = new PoolRequest(scratch.dir().getFileName().toString(), entry, output, params, request.actor(), List.of(),
                        request.visibility() == null ? "" : request.visibility().signature(), request.requestClass(), request.seed(), scratch, files,
                        control.deadline(), control::cancelled, p -> progress(control, p), s.cpuSeconds());
                PoolResult result = pool.submit(pr);
                tables.add(table(output, result, scratch, control));
                findings.addAll(findings(result.meta(), notes));
            }
        }
        Answer a = Answers.of(context, this, request, tables, missing);
        a = notes.isEmpty() ? a : Answers.withNotes(a, notes);
        return findings.isEmpty() ? a : Answers.withFindings(a, findings);
    }

    /**
     * The data quality findings a worker reports in its answer's {@code meta.findings} (engine API 0.1.12, {@link Finding}): each a map of
     * kind, date, rule, onFail, checked, failing, words and sampleKeys. One that is not a map or names no kind or rule is left out with a note.
     */
    static List<Finding> findings(Map<String, Object> meta, List<String> notes) {
        Object raw = meta == null ? null : meta.get("findings");
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            notes.add("the worker's meta.findings is not a list: left out");
            return List.of();
        }
        List<Finding> out = new ArrayList<>();
        int bad = 0;
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                bad++;
                continue;
            }
            try {
                List<String> keys = m.get("sampleKeys") instanceof List<?> k ? k.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList() : List.of();
                out.add(new Finding(text(m.get("kind")), text(m.get("date")), text(m.get("rule")), text(m.get("onFail")), count(m.get("checked")),
                        count(m.get("failing")), text(m.get("words")), keys));
            } catch (IllegalArgumentException e) {
                bad++;
            }
        }
        if (bad > 0) {
            notes.add(bad + " of the worker's findings name no kind or rule: left out");
        }
        return out;
    }

    private static String text(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static long count(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return o == null ? 0 : Long.parseLong(String.valueOf(o).strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** The output's table: a table file the worker wrote under {@code out/}, else the small rows it answered. */
    private Table table(String output, PoolResult result, Scratch scratch, Control control) throws EngineException {
        String rel = result.tables().get(output);
        if (rel == null) {
            try {
                return Outputs.table(descriptor, output, result.rows());
            } catch (IllegalArgumentException e) {
                throw new EngineException(Codes.PROTOCOL, Kind.FAILED, "the worker's rows do not fit the output " + output + ": " + e.getMessage());
            }
        }
        Path file;
        try {
            file = scratch.outFile(rel);
        } catch (PoolException e) {
            throw new EngineException(Codes.PROTOCOL, Kind.FAILED, e.getMessage());
        }
        return context.tableFiles().read(file, descriptor.schema(output), pool.settings().maxRows(), control);
    }

    /** Reads the tables the output reads (its needs, then the inputs it takes when given) as the caller and writes them as table files; an absent needed one is a missing input. */
    private Map<String, String> hand(Descriptor.Output spec, String output, Scratch scratch, List<Missing> missing, List<String> notes, Control control)
            throws EngineException {
        Map<String, String> files = new LinkedHashMap<>();
        List<String> names = new ArrayList<>(descriptor.needs(output));
        spec.optional().stream().filter(n -> !names.contains(n)).forEach(names::add);
        for (String name : names) {
            Descriptor.Input in = descriptor.inputs().get(name);
            if (in == null || in.columns().isEmpty()) {
                continue;
            }
            InputTable table = inputs.table(name);
            if (!table.present()) {
                if (descriptor.needs(output).contains(name)) {
                    missing.add(new Missing(name, in.contract(), snapshot, List.of(), List.of(output)));
                } else {
                    notes.add("answered without " + name + ": " + output);                      // specification 8.2 rule 5
                }
                continue;
            }
            List<String> lack = in.columns().stream().filter(c -> !table.columns().contains(c)).toList();
            if (!lack.isEmpty()) {
                missing.add(new Missing(name, in.contract(), snapshot, lack, List.of(output)));
                continue;
            }
            List<FrameFiles.Col> cols = new ArrayList<>();
            for (String c : in.columns()) {
                cols.add(new FrameFiles.Col(c, types.getOrDefault(name + "." + c, "string")));
            }
            try {
                FrameFiles.write(context.tableFiles(), table, cols, scratch.input(name), pool.settings().maxInputRows(), control);
            } catch (IllegalArgumentException e) {
                throw new EngineException(Codes.REQUEST, Kind.REFUSED, e.getMessage());
            }
            files.put(name, Scratch.relative(name));
        }
        return files;
    }

    private static void progress(Control control, Map<String, Object> p) {
        Object done = p.get("done");
        Object of = p.get("of");
        if (done instanceof Number d && of instanceof Number o && o.doubleValue() > 0) {
            control.progress(Math.min(1.0, d.doubleValue() / o.doubleValue()), d.longValue() + " of " + o.longValue());
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            meter.sessionClosed();
        }
    }
}
