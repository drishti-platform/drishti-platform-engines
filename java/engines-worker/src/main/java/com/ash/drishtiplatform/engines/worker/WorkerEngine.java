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

import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.api.engine.EngineBase;
import com.ash.drishtiplatform.api.engine.EngineContext;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.Inputs;
import com.ash.drishtiplatform.api.engine.Options;
import com.ash.drishtiplatform.api.engine.RequestClass;
import com.ash.drishtiplatform.api.engine.Session;
import com.ash.drishtiplatform.api.engine.Snapshot;
import com.ash.drishtiplatform.api.engine.TableFiles;
import com.ash.drishtiplatform.api.engine.Worker;
import com.ash.drishtiplatform.api.engine.Workers;
import com.ash.drishtiplatform.engines.python.Codes;
import com.ash.drishtiplatform.engines.python.Folders;
import com.ash.drishtiplatform.engines.python.PoolRequest;
import com.ash.drishtiplatform.engines.python.PoolResult;
import com.ash.drishtiplatform.engines.python.PoolSettings;
import com.ash.drishtiplatform.engines.python.PythonPool;
import com.ash.drishtiplatform.engines.python.Scratch;
import com.ash.drishtiplatform.engines.python.Sdk;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The language-neutral shell that hosts an engine written in another language (specification 14.1). An author writes a class in the worker's own
 * language and a descriptor with {@code worker: <kind>:<module>:<Class>}; this class is the engine's Java side, so the author writes no Java beyond a
 * one-line subclass the build generates. It starts no process itself (a JAR's scan forbids it): it asks the host's worker seam
 * ({@code EngineContext.workers()}) for one supervised set of worker processes a pool (the unnamed {@code default} pool from the engine's options, and
 * each named pool of the {@code pools} document), and it speaks to them only in the wire's frames: a JSON header plus table files in and out. The
 * language is named in one place only, {@link WorkerKinds}.
 *
 * <p>The lifecycle rules, the meter, the failure words and the health are {@link EngineBase}'s. The options are the {@link PoolSettings} vocabulary
 * (every key optional here: an engine that declares none runs on the shipped defaults). Health is the pools' own states plus the worker's own verdict,
 * which {@link #probe()} asks for with the {@code health} call kind and which {@code health()} then reads without any I/O.
 */
public class WorkerEngine extends EngineBase {

    /** The unnamed pool: the engine's own options. */
    public static final String DEFAULT = "default";
    /** The call kind that asks a worker engine for its own verdict. */
    public static final String HEALTH_KIND = "health";
    /** The resource folder (with its index) that holds the engine author's own package in the engine JAR. */
    public static final String CODE_RESOURCES = "engine-code/";
    /** The option that lists the Data Protocol type of an input's non-text columns, {@code INPUT.COLUMN:type} each. */
    public static final String COLUMN_TYPES = "column-types";
    /**
     * The option by which a descriptor says how its class reads its inputs: {@code files} (the default: table files the host writes) or
     * {@code mapped} (it reads through the SDK's columns and vectors, so it may be handed the host's own file when the caller sees all of it).
     */
    public static final String WORKER_INPUTS = "worker-inputs";

    private static final java.util.concurrent.atomic.AtomicLong PROBES = new java.util.concurrent.atomic.AtomicLong();

    private final ClassLoader resources;
    private final WorkerKinds kind;
    private final String entry;
    private final Code code;
    private volatile Map<String, PoolSettings> settings = Map.of();
    private volatile Map<String, PythonPool> pools = Map.of();
    private volatile Map<String, String> columnTypes = Map.of();
    private volatile boolean mappedInputs;
    private volatile Path scratch;
    private volatile List<String> codePath = List.of();
    private volatile Workers workers = Workers.NONE;
    private volatile Instant probedAt;
    private volatile List<String> verdict = List.of();

    /** The author's package when it is not in a JAR's resources: read at each start of the engine, never kept. */
    @FunctionalInterface
    public interface Code {

        /** The files of the package, path on the worker to bytes; an {@link java.io.IOException} says in words why it cannot be used. */
        Map<String, byte[]> read() throws java.io.IOException;
    }

    /**
     * An engine whose descriptor names its worker ({@code worker: <kind>:<module>:<Class>}); a descriptor without one is refused in words. (The
     * engine host pairs a descriptor with a registered class only when the descriptor has no {@code worker:}, so a JAR's descriptor leaves it out and its
     * generated class names the worker: {@link #WorkerEngine(Descriptor, ClassLoader, String)}.)
     */
    protected WorkerEngine(Descriptor descriptor, ClassLoader resources) {
        this(descriptor, resources, WorkerKinds.resolve(descriptor.worker()), null);
    }

    /** An engine whose generated class names its worker, {@code <kind>:<module>:<Class>}: the one place a module's engine says which class it runs. */
    protected WorkerEngine(Descriptor descriptor, ClassLoader resources, String worker) {
        this(descriptor, resources, WorkerKinds.resolve(worker), null);
    }

    /** As {@link #WorkerEngine(Descriptor, ClassLoader, String)}, with the author's package from {@code code} and not from {@code resources}. */
    protected WorkerEngine(Descriptor descriptor, ClassLoader resources, String worker, Code code) {
        this(descriptor, resources, WorkerKinds.resolve(worker), java.util.Objects.requireNonNull(code));
    }

    /** An engine of {@code kind} serving {@code entry} ({@code module:Class}), for an engine whose descriptor does not say. */
    protected WorkerEngine(Descriptor descriptor, ClassLoader resources, WorkerKinds kind, String entry) {
        this(descriptor, resources, new WorkerKinds.Entry(kind, entry), null);
    }

    private WorkerEngine(Descriptor descriptor, ClassLoader resources, WorkerKinds.Entry e, Code code) {
        super(descriptor);
        this.resources = resources;
        this.kind = e.kind();
        this.entry = e.entry();
        this.code = code;
    }

    /** The kind of worker this engine runs. */
    public final WorkerKinds workerKind() {
        return kind;
    }

    /** The worker engine this one serves, {@code module:Class}. */
    public final String workerEntry() {
        return entry;
    }

    /** The engine's name in the sentences it says, such as {@code python}. */
    protected final String word() {
        return descriptor().id();
    }

    // ------------------------------------------------------------------------------------------------------------ lifecycle

    /** Lifecycle 1: the options are checked and the host's worker seam is held; a host without one refuses in words (the engine is off there). */
    @Override
    protected void onInit(EngineContext ctx) throws EngineException {
        Workers w = ctx.workers();
        if (w.offers().isEmpty()) {
            throw new EngineException("ENG-7005", Kind.UNAVAILABLE, "this host starts no worker processes: the " + word() + " engine cannot run here, "
                    + "and is off on this host");
        }
        if (ctx.tableFiles() == TableFiles.NONE) {
            throw new EngineException("ENG-7006", Kind.UNAVAILABLE, "this host writes no table files: the " + word() + " engine hands frames to its workers "
                    + "as table files and takes results back the same way, so it cannot run here, and is off on this host");
        }
        Map<String, PoolSettings> all = new LinkedHashMap<>();
        try {
            Options o = withDefaults(ctx.options());
            PoolSettings base = PoolSettings.of(o, serves());
            all.put(DEFAULT, base);
            all.putAll(PoolSettings.pools(o.all().get("pools"), base, kind));
            this.columnTypes = columnTypes(o.all().get(COLUMN_TYPES));
            this.mappedInputs = mappedInputs(o.all().get(WORKER_INPUTS));
        } catch (IllegalArgumentException e) {
            throw new EngineException(Codes.REQUEST, Kind.REFUSED, "the options of " + descriptor().id() + " do not make a pool: " + e.getMessage());
        }
        this.workers = w;
        this.settings = Map.copyOf(all);
    }

    /** The worker engines the unnamed pool serves: this engine's entry (the python engine adds the kind's own through its descriptor). */
    protected List<String> serves() {
        return List.of(entry);
    }

    /** Lifecycle 2: the worker package and the author's package are laid under the work folder and every pool is made (one the host cannot offer is off, in words). */
    @Override
    protected void onStart() throws EngineException {
        EngineContext ctx = context();
        Path work = ctx.workDir().toAbsolutePath().normalize();
        List<String> path = new ArrayList<>();
        try {
            Folders.privateFolder(work);
            Scratch.sweep(work.resolve("scratch"));
            path.add(work.relativize(Sdk.install(work.resolve("sdk"), resources, kind.resources(), kind.marker())).toString().replace('\\', '/'));
            if (code != null) {
                path.add(work.relativize(Sdk.install(work.resolve("code"), code.read())).toString().replace('\\', '/'));
            } else if (resources.getResource(CODE_RESOURCES + WorkerKinds.INDEX) != null) {
                path.add(work.relativize(Sdk.install(work.resolve("code"), resources, CODE_RESOURCES, null)).toString().replace('\\', '/'));
            }
        } catch (java.io.IOException | RuntimeException e) {
            throw new EngineException("ENG-5020", Kind.UNAVAILABLE, "the " + word() + " engine's worker package could not be laid under " + work + ": " + e.getMessage());
        }
        Map<String, PythonPool> made = new LinkedHashMap<>();
        for (Map.Entry<String, PoolSettings> e : settings.entrySet()) {
            made.put(e.getKey(), PythonPool.open(ctx.clock(), e.getKey(), e.getValue(), workers, work.resolve("scratch"), path, kind));
        }
        this.scratch = work.resolve("scratch");
        this.codePath = List.copyOf(path);
        this.pools = made;
    }

    /** Lifecycle 3: no new work; requests in flight finish; workers stay. */
    @Override
    protected void onSuspend() {
        pools.values().forEach(PythonPool::suspend);
    }

    /** Lifecycle 4: cheap; the workers were kept. */
    @Override
    protected void onResume() {
        pools.values().forEach(PythonPool::resume);
    }

    /** Lifecycle 5: no worker process is left (the pools are closed and the extracted packages removed). */
    @Override
    protected void onShutdown() {
        EngineContext ctx = context();
        Map<String, PythonPool> made = pools;
        pools = Map.of();
        made.values().forEach(PythonPool::close);
        if (ctx != null) {
            for (String folder : List.of("sdk", "code")) {
                try {
                    Folders.delete(ctx.workDir().resolve(folder));
                } catch (java.io.IOException e) {
                    System.getLogger(WorkerEngine.class.getName()).log(System.Logger.Level.WARNING, "the worker package could not be removed: {0}", e.getMessage());
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------ health

    /**
     * Why a running engine is impaired, from the pools' own states ({@code Worker.status()}) and the worker's last verdict ({@link #probe()}): a set
     * whose breaker opened or that is stopped, and the pool the kind names as the one people's code runs in when the host cannot offer it. Another
     * pool being off is in the notes, not in the health. No I/O.
     */
    @Override
    protected List<String> healthReasons() {
        List<String> why = new ArrayList<>();
        PythonPool strict = pools.get(kind.strictPool());
        for (PythonPool p : pools.values()) {
            Worker.Status s = p.status();
            if (p.offWords() != null) {
                if (p == strict) {
                    why.add(p.offWords());
                }
            } else if (s.failed() || Worker.Status.STOPPED.equals(s.state())) {
                why.add("worker pool " + p.name() + ": " + s.state() + (s.words() == null || s.words().isBlank() ? "" : " (" + s.words() + ")"));
            }
        }
        why.addAll(verdict);
        return why;
    }

    /**
     * Asks the worker engine for its own verdict (the {@code health} call kind) and keeps it for {@link #health()}: DEGRADED with the worker's
     * reasons when it says anything but UP, and also when it cannot be asked. Call it from a timer or Admin; it does I/O, so health() itself never does.
     *
     * @return the verdict's reasons (empty: UP)
     */
    public List<String> probe() {
        List<String> now;
        try {
            PythonPool p = pools.get(DEFAULT);
            if (p == null || p.offWords() != null) {
                now = List.of();
            } else {
                Scratch s = Scratch.create(p.scratchRoot(), "health." + PROBES.incrementAndGet());
                try {
                    PoolResult r = p.submit(new PoolRequest(s.dir().getFileName().toString(), entry, HEALTH_KIND, Map.of(), "health", List.of(), "",
                            RequestClass.INTERACTIVE, 0, s, Map.of(), null, () -> false, m -> { }, 0));
                    now = reasons(r);
                } finally {
                    s.close();
                }
            }
        } catch (EngineException | RuntimeException e) {
            now = List.of("worker health: the engine could not be asked (" + e.getMessage() + ")");
        }
        this.verdict = List.copyOf(now);
        this.probedAt = context() == null ? null : context().clock().instant();
        return verdict;
    }

    /** When the worker was last asked, or null. */
    public Instant probedAt() {
        return probedAt;
    }

    private static List<String> reasons(PoolResult r) {
        Object state = r.meta().get("state");
        if (state == null || "UP".equals(String.valueOf(state))) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        if (r.meta().get("reasons") instanceof List<?> l) {
            l.forEach(x -> out.add("worker health " + state + ": " + x));
        }
        if (out.isEmpty()) {
            out.add("worker health: the engine says " + state);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------ sessions

    @Override
    public Session session(Snapshot snapshot, Inputs inputs, Control control) throws EngineException {
        requireServing();
        PythonPool p = pools.get(DEFAULT);
        if (p == null) {
            throw new EngineException("ENG-5020", Kind.REFUSED, "the " + word() + " engine has no pool; no session opens");
        }
        return new WorkerSession(context(), descriptor(), p, entry, snapshot, inputs, meter(), columnTypes, mappedInputs);
    }

    @Override
    public List<String> notes() {
        List<String> notes = new ArrayList<>();
        pools.values().forEach(p -> notes.addAll(p.notes()));
        return notes.isEmpty() ? List.of(word() + " pool: not started") : notes;
    }

    // ------------------------------------------------------------------------------------------------------------ for subclasses

    /** The pools made at start, by name. */
    protected final Map<String, PythonPool> pools() {
        return pools;
    }

    /** Replaces the pools (a subclass that makes one on first use). */
    protected final void pools(Map<String, PythonPool> next) {
        this.pools = next;
    }

    /** The settings of each pool, by name, from the options. */
    protected final Map<String, PoolSettings> settings() {
        return settings;
    }

    protected final Workers workers() {
        return workers;
    }

    /** The scratch root, or null before start. */
    protected final Path scratch() {
        return scratch;
    }

    /** The worker's code path, relative to the work folder. */
    protected final List<String> codePath() {
        return codePath;
    }

    // ------------------------------------------------------------------------------------------------------------ options

    private static Options withDefaults(Options given) {
        TreeMap<String, Object> all = new TreeMap<>(PoolSettings.optionDefaults());
        all.putAll(given.all());
        return () -> all;
    }

    private static boolean mappedInputs(Object v) {
        if (v == null || "files".equals(v)) {
            return false;
        }
        if ("mapped".equals(v)) {
            return true;
        }
        throw new IllegalArgumentException(WORKER_INPUTS + " is files or mapped, not '" + v + "'");
    }

    private static Map<String, String> columnTypes(Object v) {
        Map<String, String> out = new LinkedHashMap<>();
        if (v instanceof List<?> l) {
            for (Object o : l) {
                String t = String.valueOf(o);
                int i = t.lastIndexOf(':');
                if (i <= 0 || i == t.length() - 1 || t.indexOf('.') < 0 || t.indexOf('.') > i) {
                    throw new IllegalArgumentException(COLUMN_TYPES + " lists INPUT.COLUMN:type, not '" + t + "'");
                }
                out.put(t.substring(0, i).strip(), t.substring(i + 1).strip());
            }
        }
        return Map.copyOf(out);
    }
}
