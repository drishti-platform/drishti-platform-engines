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

import static org.assertj.core.api.Assertions.assertThat;

import com.ash.drishtiplatform.api.engine.ColumnSchema;
import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.engines.python.PoolSettings;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.Health;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.api.engine.TableFiles;
import com.ash.drishtiplatform.api.engine.TableSchema;
import com.ash.drishtiplatform.api.engine.host.Budget;
import com.ash.drishtiplatform.api.engine.host.HostContext;
import com.ash.drishtiplatform.api.engine.host.Params;
import com.ash.drishtiplatform.api.engine.host.process.Supervisor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The shell on real workers: an engine whose generated class names {@code python:tests_engine.echo:Echo} starts, answers its health and closes; the options set
 * its limits; a worker whose own health says DEGRADED makes the engine DEGRADED with its reason (and health() itself does no I/O). The interpreter is the
 * one in {@code DRISHTI_PYTHON}; without one with pyarrow the test FAILS in words (it never skips).
 */
class WorkerEngineTest {

    @TempDir Path dir;
    Supervisor supervisor;
    ExecutorService ex = Executors.newSingleThreadExecutor();

    private static String python() {
        String named = System.getenv("DRISHTI_PYTHON");
        return named == null || named.isBlank() ? "python3" : named;
    }

    @BeforeEach
    void up() throws Exception {
        supervisor = new Supervisor(dir.resolve("engines"), Supervisor.Os.current(), python());
        assertThat(supervisor.pythonVerdict()).as("DRISHTI_PYTHON must name a Python the workers can use").isNull();
    }

    @AfterEach
    void down() {
        ex.shutdownNow();
        supervisor.close();
    }

    /** A table-file service that is present (so the engine starts) and is never asked: the health call hands no table over. */
    private static final TableFiles PRESENT = new TableFiles() {
        @Override
        public Written write(InputTable table, List<ColumnSchema> columns, Path file, long maxRows, Control control) throws EngineException {
            throw new AssertionError("health hands no table over");
        }

        @Override
        public Table read(Path file, TableSchema schema, long maxRows, Control control) throws EngineException {
            throw new AssertionError("health reads no table");
        }
    };

    private HostContext context(Descriptor d, String name, Map<String, Object> options) throws Exception {
        Path work = Files.createDirectories(dir.resolve(name));
        return new HostContext(d, Params.options(d, new LinkedHashMap<>(options)), work, Clock.systemUTC(), ex, new Budget(1 << 28), Map.of(),
                s -> Optional.empty(), s -> new TreeMap<>(), supervisor.workersFor(name, work)).tableFiles(PRESENT);
    }

    @Test
    void aDescriptorWithAWorkerStartsAnswersItsHealthAndCloses() throws Exception {
        TestsEngine e = new TestsEngine();
        assertThat(e.workerKind()).isSameAs(WorkerKinds.PYTHON);
        assertThat(e.workerEntry()).isEqualTo("tests_engine.echo:Echo");
        e.init(context(e.descriptor(), "tests-engine", Map.of()));
        e.start();
        try {
            assertThat(e.probe()).isEmpty();
            assertThat(e.health().state()).isEqualTo(Health.State.UP);
            assertThat(e.probedAt()).isNotNull();
        } finally {
            e.shutdown();
        }
        assertThat(e.health().state()).isEqualTo(Health.State.DOWN);
    }

    @Test
    void limitsComeFromTheOptions() throws Exception {
        TestsEngine e = new TestsEngine();
        e.init(context(e.descriptor(), "tests-limits", Map.of("timeout-seconds", 7, "memory-mb", 512)));
        try {
            PoolSettings s = e.poolSettings().get(WorkerEngine.DEFAULT);
            assertThat(s.timeout().toSeconds()).isEqualTo(7);
            assertThat(s.memoryBytes()).isEqualTo(512L << 20);
            assertThat(s.engines()).containsExactly("tests_engine.echo:Echo");
        } finally {
            e.shutdown();
        }
    }

    @Test
    void aWorkersOwnDegradedVerdictMakesTheEngineDegradedWithItsReason() throws Exception {
        SickEngine e = new SickEngine();
        e.init(context(e.descriptor(), "tests-sick", Map.of()));
        e.start();
        try {
            assertThat(e.health().state()).as("before the worker is asked, health() knows nothing and does no I/O").isEqualTo(Health.State.UP);
            assertThat(e.probe()).containsExactly("worker health DEGRADED: the reference table is 2 days old");
            Health h = e.health();
            assertThat(h.state()).isEqualTo(Health.State.DEGRADED);
            assertThat(h.reasons()).containsExactly("worker health DEGRADED: the reference table is 2 days old");
        } finally {
            e.shutdown();
        }
    }

    /** The package supplied by the host (no JAR): it runs, a tampered folder left by a killed run is written again, and a package that cannot be read stops the start in words. */
    @Test
    void aSuppliedPackageRunsAndAFolderLeftBehindIsNeverTrusted() throws Exception {
        Descriptor d = new TestsEngine().descriptor();
        Map<String, byte[]> code = Map.of("tests_engine/__init__.py", new byte[0],
                "tests_engine/echo.py", Files.readAllBytes(Path.of("src/test/resources/engine-code/tests_engine/echo.py")));
        Path root = dir.resolve("supplied").resolve("code");
        Path left = com.ash.drishtiplatform.engines.python.Sdk.install(root, code);
        Path file = left.resolve("tests_engine/echo.py");
        assertThat(left.getFileName().toString()).as("the full digest").hasSize(96);
        assertThat(file.toFile().setWritable(true)).isTrue();
        Files.writeString(file, "raise SystemExit('not the checked code')");
        SuppliedWorkerEngine e = new SuppliedWorkerEngine(d, getClass().getClassLoader(), "python:tests_engine.echo:Echo", () -> code);
        e.init(context(d, "supplied", Map.of()));
        e.start();
        try {
            assertThat(Files.readAllBytes(file)).isEqualTo(code.get("tests_engine/echo.py"));
            assertThat(e.probe()).isEmpty();
        } finally {
            e.shutdown();
        }
        assertThat(root).doesNotExist();
        SuppliedWorkerEngine gone = new SuppliedWorkerEngine(d, getClass().getClassLoader(), "python:tests_engine.echo:Echo", () -> {
            throw new java.io.IOException("the file echo.py changed since it was checked");
        });
        gone.init(context(d, "supplied-gone", Map.of()));
        org.assertj.core.api.Assertions.assertThatThrownBy(gone::start).isInstanceOf(EngineException.class).hasMessageContaining("echo.py changed");
        gone.shutdown();
    }
}
