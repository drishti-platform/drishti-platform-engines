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
import com.ash.drishtiplatform.api.engine.MappedInput;
import com.ash.drishtiplatform.api.engine.Missing;
import com.ash.drishtiplatform.api.engine.Request;
import com.ash.drishtiplatform.api.engine.Session;
import com.ash.drishtiplatform.api.engine.Snapshot;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.api.engine.TableFiles;
import com.ash.drishtiplatform.engines.python.Codes;
import com.ash.drishtiplatform.engines.python.Folders;
import com.ash.drishtiplatform.engines.python.FrameFiles;
import com.ash.drishtiplatform.engines.python.Leases;
import com.ash.drishtiplatform.engines.python.MatrixFiles;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A session of a worker engine: each asked output is one call of the output's name to the worker engine, with the output's inputs read as the caller
 * (the host has applied row rules and masks), read once a request and handed over as table files under the request's scratch folder (a vector
 * column as a matrix file), or, for an engine that asks for it and a caller who sees everything, as the host's own file read in place; the answer
 * is read back as the output's table (a table file the worker wrote, or its small rows). It holds no viewer's data after the call: the scratch
 * folder goes with it and every hold on a file is let go.
 */
final class WorkerSession implements Session {

    private static final AtomicLong SEQ = new AtomicLong();
    private static final System.Logger LOG = System.getLogger(WorkerSession.class.getName());
    /** The most inputs of one request read at the same time. */
    static final int AT_ONCE = 4;

    private final EngineContext context;
    private final Descriptor descriptor;
    private final PythonPool pool;
    private final String entry;
    private final Snapshot snapshot;
    private final Inputs inputs;
    private final EngineMeter meter;
    private final Map<String, String> types;
    private final boolean mappedInputs;
    private volatile boolean closed;

    WorkerSession(EngineContext context, Descriptor descriptor, PythonPool pool, String entry, Snapshot snapshot, Inputs inputs, EngineMeter meter,
            Map<String, String> types, boolean mappedInputs) {
        this.context = context;
        this.descriptor = descriptor;
        this.pool = pool;
        this.entry = entry;
        this.snapshot = snapshot;
        this.inputs = inputs;
        this.meter = meter;
        this.types = types;
        this.mappedInputs = mappedInputs;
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
        Map<String, Descriptor.Output> specs = new LinkedHashMap<>();
        Set<String> wanted = new LinkedHashSet<>();
        for (String output : request.outputs()) {
            Descriptor.Output spec = descriptor.output(output);
            if (spec == null) {
                throw new EngineException(Codes.REQUEST, Kind.REFUSED, "the " + descriptor.id() + " engine has no output " + output);
            }
            specs.put(output, spec);
            names(spec, output).stream().filter(this::declared).forEach(wanted::add);
        }
        long id = SEQ.incrementAndGet();
        try (Scratch scratch = Scratch.create(pool.scratchRoot(), request.id() + "." + id)) {
            try (Holds holds = new Holds()) {                  // let go before the scratch folder goes
                Map<String, Handed> handed = hand(List.copyOf(wanted), scratch, holds, control);
                for (Map.Entry<String, Descriptor.Output> o : specs.entrySet()) {
                    control.check();
                    call(request, o.getKey(), o.getValue(), scratch, handed, tables, missing, notes, findings, control);
                }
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

    /** The inputs an output reads: its needs, then the ones it takes when given. */
    private List<String> names(Descriptor.Output spec, String output) {
        List<String> names = new ArrayList<>(descriptor.needs(output));
        spec.optional().stream().filter(n -> !names.contains(n)).forEach(names::add);
        return names;
    }

    private boolean declared(String name) {
        Descriptor.Input in = descriptor.inputs().get(name);
        return in != null && !in.columns().isEmpty();
    }

    /** Calls the worker for one output with its own inputs; an absent needed one is a missing input. */
    private void call(Request request, String output, Descriptor.Output spec, Scratch scratch, Map<String, Handed> handed, List<Table> tables,
            List<Missing> missing, List<String> notes, List<Finding> findings, Control control) throws EngineException {
        Map<String, String> files = new LinkedHashMap<>();
        Map<String, Map<String, Object>> leases = new LinkedHashMap<>();
        List<Missing> lacking = new ArrayList<>();
        for (String name : names(spec, output)) {
            Handed h = handed.get(name);
            if (h == null) {
                continue;
            }
            Descriptor.Input in = descriptor.inputs().get(name);
            if (h.absent()) {
                if (descriptor.needs(output).contains(name)) {
                    lacking.add(new Missing(name, in.contract(), snapshot, List.of(), List.of(output)));
                } else {
                    notes.add("answered without " + name + ": " + output);                      // specification 8.2 rule 5
                }
            } else if (!h.lack().isEmpty()) {
                lacking.add(new Missing(name, in.contract(), snapshot, h.lack(), List.of(output)));
            } else {
                if (h.file() != null) {
                    files.put(name, h.file());
                }
                leases.putAll(h.leases());
            }
        }
        if (!lacking.isEmpty()) {
            missing.addAll(lacking);
            return;
        }
        PoolSettings s = pool.settings();
        PoolRequest pr = new PoolRequest(scratch.dir().getFileName().toString(), entry, output, new LinkedHashMap<>(request.params()), request.actor(),
                List.of(), request.visibility() == null ? "" : request.visibility().signature(), request.requestClass(), request.seed(), scratch, files,
                control.deadline(), control::cancelled, p -> progress(control, p), s.cpuSeconds(), leases);
        PoolResult result = pool.submit(pr);
        tables.add(table(output, result, scratch, control));
        findings.addAll(findings(result.meta(), notes));
        try {
            Folders.delete(scratch.dir().resolve("out"));      // the table read stays mapped; the next call starts with an empty out folder
        } catch (java.io.IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "the out folder of {0} is removed with the request: {1}", output, e.getMessage());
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

    /**
     * One input as it is handed to every output that reads it: absent, lacking columns, or a written table file and its leases (the host's
     * own file read in place, or the matrix of the vector column).
     */
    private record Handed(boolean absent, List<String> lack, String file, Map<String, Map<String, Object>> leases) {

        static Handed missing() {
            return new Handed(true, List.of(), null, Map.of());
        }

        static Handed lacking(List<String> columns) {
            return new Handed(false, columns, null, Map.of());
        }
    }

    /**
     * Reads the inputs as the caller, once a request and at most {@link #AT_ONCE} at a time on the host's engine threads (the calling thread
     * takes its share, so a busy host slows the reads and never stops them). A read the memory budget refuses while others run is made again
     * on its own: the budget is never made larger.
     */
    private Map<String, Handed> hand(List<String> names, Scratch scratch, Holds holds, Control control) throws EngineException {
        Map<String, Handed> out = new LinkedHashMap<>();
        AtomicLong written = new AtomicLong();
        for (int from = 0; from < names.size(); from += AT_ONCE) {
            control.check();
            List<String> batch = names.subList(from, Math.min(from + AT_ONCE, names.size()));
            List<FutureTask<Handed>> tasks;
            try {
                tasks = Holds.readAll(context.executor(),
                        batch.stream().<Callable<Handed>>map(n -> () -> handOne(n, scratch, written, holds, control)).toList());
            } catch (InterruptedException e) {
                throw interrupted();
            }
            Throwable failed = null;
            List<Integer> again = new ArrayList<>();
            for (int i = 0; i < tasks.size(); i++) {
                try {
                    out.put(batch.get(i), tasks.get(i).get());
                } catch (ExecutionException e) {
                    if (tasks.size() > 1 && e.getCause() instanceof EngineException x
                            && ("ENG-5002".equals(x.code()) || "ENG-7007".equals(x.code()))) {
                        again.add(i);
                    } else if (failed == null) {
                        failed = e.getCause();
                    }
                } catch (InterruptedException e) {
                    throw interrupted();
                }
            }
            if (failed instanceof EngineException x) {
                throw x;
            }
            if (failed instanceof RuntimeException x) {
                throw x;
            }
            if (failed instanceof Error x) {
                throw x;
            }
            for (int i : again) {
                out.put(batch.get(i), handOne(batch.get(i), scratch, written, holds, control));
            }
        }
        return out;
    }

    private static EngineException interrupted() {
        Thread.currentThread().interrupt();
        return new EngineException("ENG-5010", Kind.CANCELLED, "the request was cancelled while its inputs were read");
    }

    private Handed handOne(String name, Scratch scratch, AtomicLong written, Holds holds, Control control) throws EngineException {
        Descriptor.Input in = descriptor.inputs().get(name);
        InputTable table = inputs.table(name);
        String vector = in.vector();
        if (mappedInputs) {
            List<String> all = new ArrayList<>(in.columns());
            if (vector != null && !all.contains(vector)) {
                all.add(vector);
            }
            Handed leased = lease(name, table, all, holds);
            if (leased != null) {
                return leased;                                       // nothing read, nothing copied, nothing written
            }
        }
        if (!table.present()) {
            return Handed.missing();
        }
        List<String> lack = in.columns().stream().filter(c -> !table.columns().contains(c)).toList();
        if (!lack.isEmpty()) {
            return Handed.lacking(lack);
        }
        PoolSettings s = pool.settings();
        List<String> scalars = in.columns().stream().filter(c -> !c.equals(vector)).toList();
        String file = null;
        long bytes = 0;                                              // counted in the request's total only when the whole input is written
        try {
            if (!scalars.isEmpty()) {
                List<FrameFiles.Col> cols = new ArrayList<>();
                for (String c : scalars) {
                    cols.add(new FrameFiles.Col(c, types.getOrDefault(name + "." + c, "string")));
                }
                TableFiles.Written w = FrameFiles.write(context.tableFiles(), table, cols, scratch.input(name), s.maxInputRows(), control);
                bytes = w.bytes();
                if (written.get() + bytes > s.maxInputBytes()) {
                    throw MatrixFiles.tooBig(name, s.maxInputBytes());
                }
                file = Scratch.relative(name);
            }
            if (vector == null) {
                count(written, bytes, name, s);
                return new Handed(false, List.of(), file, Map.of());
            }
            Path matrix = scratch.dir().resolve("in").resolve(name + ".matrix");
            MatrixFiles.Matrix m = MatrixFiles.write(table, vector, matrix, scratch.dir().resolve("in").resolve(name + ".len"), s.maxInputRows(),
                    s.maxInputBytes() - written.get() - bytes, control);
            count(written, bytes + m.bytes(), name, s);
            Map<String, Object> l = Leases.of(MappedInput.matrix(matrix, 0, m.rows(), m.width()));
            l.put("vector", vector);
            l.put("lengths", "in/" + name + ".len");
            if (in.key().size() == 1 && scalars.contains(in.key().get(0))) {
                l.put("idColumn", in.key().get(0));
            }
            return new Handed(false, List.of(), file, Map.of(name + "#vector", l));
        } catch (IllegalArgumentException e) {
            throw new EngineException(Codes.REQUEST, Kind.REFUSED, e.getMessage());
        } catch (java.io.IOException e) {
            throw new EngineException("ENG-7010", Kind.FAILED, "the input " + name + " could not be handed to the worker: " + e.getMessage());
        }
    }

    /** Adds one input's bytes to the request's total; over {@code max-input-mb} the request is refused (inputs read at once may pass alone). */
    private static void count(AtomicLong written, long bytes, String name, PoolSettings s) throws EngineException {
        if (written.addAndGet(bytes) > s.maxInputBytes()) {
            written.addAndGet(-bytes);
            throw MatrixFiles.tooBig(name, s.maxInputBytes());
        }
    }

    /** Says once, at INFO, that the input's rows are copied for the worker instead of read in place, and why; returns null (write them). */
    private static Handed copied(String name, String why) {
        LOG.log(System.Logger.Level.INFO, "input {0} copied: {1}", name, why);
        return null;
    }

    /** The host's own file of the input, when it may be handed over; null: write the caller's rows instead. */
    private Handed lease(String name, InputTable table, List<String> columns, Holds holds) throws EngineException {
        Optional<MappedInput> mapped = table.mapped(columns);
        if (mapped.isEmpty()) {
            return copied(name, "the host offers no file to read in place (not hot, several dates, or not all of it is the caller's to see)");
        }
        MappedInput m = mapped.get();
        boolean ok = false;
        try {
            List<MappedInput> files = new ArrayList<>(List.of(m));
            files.addAll(m.more());
            if (files.size() > 1 && m.fields().values().stream().anyMatch(v -> v.startsWith("v:"))) {
                return copied(name, "the vectors of several dates are one matrix, written and mapped");
            }
            for (MappedInput f : files) {
                if (!sameCarriers(name, columns, f.fields())) {
                    return copied(name, "a file holds a column as another kind of value than the engine declares");
                }
            }
            Map<String, String> typed = new LinkedHashMap<>();
            for (String c : columns) {
                String type = types.get(name + "." + c);
                if ("integer".equals(type) || "boolean".equals(type)) {
                    typed.put(c, type);
                }
            }
            Map<String, Map<String, Object>> leases = new LinkedHashMap<>();
            for (int i = 0; i < files.size(); i++) {
                Map<String, Object> l = Leases.of(files.get(i));
                l.put("types", typed);
                if (i == 0 && files.size() > 1) {
                    l.put("parts", files.size() - 1);                 // the further files are the leases name#1, name#2, ...
                }
                leases.put(i == 0 ? name : name + "#" + i, l);
            }
            ok = true;
            LOG.log(System.Logger.Level.DEBUG, "input {0} is read in place from {1} file(s)", name, files.size());
            return holds.keep(m) ? new Handed(false, List.of(), null, leases) : Handed.missing();
        } catch (java.io.IOException e) {
            LOG.log(System.Logger.Level.WARNING, "the file of input {0} could not be leased ({1}); its rows are written instead", name, e.getMessage());
            return null;
        } finally {
            if (!ok) {
                m.close();
            }
        }
    }

    /**
     * True when the file holds every column as the engine declares it: numbers, integers and flags as numbers, everything else as text (a
     * written file would carry it so).
     */
    private boolean sameCarriers(String name, List<String> columns, Map<String, String> fields) {
        for (String c : columns) {
            String field = fields.get(c);
            if (field == null) {
                return false;
            }
            if (field.startsWith("v:")) {
                continue;
            }
            String type = types.getOrDefault(name + "." + c, "string");
            boolean numeric = "number".equals(type) || "integer".equals(type) || "boolean".equals(type);
            if (numeric != field.startsWith("n:")) {                  // a constant ("c:") is text
                return false;
            }
        }
        return true;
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
