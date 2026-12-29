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

import com.ash.drishtiplatform.api.engine.Answer;
import com.ash.drishtiplatform.api.engine.BatchSink;
import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.Filter;
import com.ash.drishtiplatform.api.engine.GroupScan;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.Inputs;
import com.ash.drishtiplatform.api.engine.MappedInput;
import com.ash.drishtiplatform.api.engine.Request;
import com.ash.drishtiplatform.api.engine.RequestClass;
import com.ash.drishtiplatform.api.engine.Scan;
import com.ash.drishtiplatform.api.engine.Snapshot;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.api.engine.VectorScan;
import com.ash.drishtiplatform.api.engine.VectorSink;
import com.ash.drishtiplatform.api.engine.host.Budget;
import com.ash.drishtiplatform.api.engine.host.HostContext;
import com.ash.drishtiplatform.api.engine.host.Params;
import com.ash.drishtiplatform.api.engine.host.arrow.ArrowTableFiles;
import com.ash.drishtiplatform.api.engine.host.process.Supervisor;
import com.ash.drishtiplatform.api.engine.inputs.RowInputs;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.arrow.memory.BufferAllocator;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.FieldVector;
import org.apache.arrow.vector.Float8Vector;
import org.apache.arrow.vector.IntVector;
import org.apache.arrow.vector.VarCharVector;
import org.apache.arrow.vector.VectorSchemaRoot;
import org.apache.arrow.vector.complex.FixedSizeListVector;
import org.apache.arrow.vector.ipc.ArrowFileWriter;
import org.apache.arrow.vector.types.FloatingPointPrecision;
import org.apache.arrow.vector.types.pojo.ArrowType;
import org.apache.arrow.vector.types.pojo.FieldType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A session end to end on a real worker: the same rows give the same sums, to the bit of a Java sum, read in place from the host's file and
 * written for the worker; a caller the host gives no file (a row rule) reaches the worker with no lease and only their rows. The
 * interpreter is the one in {@code DRISHTI_PYTHON}.
 */
class WorkerSessionInputsTest {

    private static final int WIDTH = 3;
    private static final String[] IDS = {"p1", "p2", "p3", "p4", "p5"};
    private static final String[] BOOKS = {"A", "B", "A", "B", "A"};

    @TempDir Path dir;

    private static double pnl(int row, int scenario) {
        return (row + 1) * 0.1 + scenario * 100.3;
    }

    /** The Java sum, per book and scenario, of the rows of the books given. */
    private static Map<String, Double> javaSum(Set<String> books) {
        Map<String, Double> out = new TreeMap<>();
        for (int i = 0; i < IDS.length; i++) {
            for (int s = 0; s < WIDTH && books.contains(BOOKS[i]); s++) {
                out.merge(BOOKS[i] + "/" + s, pnl(i, s), Double::sum);
            }
        }
        return out;
    }

    @Test
    void leasedAndWrittenInputsSumTheSameAsJava() throws Exception {
        Path hot = dir.resolve("paths.arrow");
        writeHot(hot);
        AtomicInteger released = new AtomicInteger();
        Set<String> all = Set.of("A", "B");

        Result written = ask("files", rows(null), dir.resolve("w"));
        Result leased = ask("mapped", offering(rows(null), hot, released), dir.resolve("l"));
        Result ruled = ask("mapped", rows(new Filter.Eq("BOOK", "A")), dir.resolve("r"));

        assertThat(written.sums()).isEqualTo(javaSum(all));
        assertThat(leased.sums()).isEqualTo(javaSum(all));
        assertThat(ruled.sums()).isEqualTo(javaSum(Set.of("A")));
        assertThat(written.leased()).containsExactly(0L);
        assertThat(leased.leased()).as("the worker was given a lease").containsExactly(1L);
        assertThat(ruled.leased()).as("no lease for a caller with a row rule").containsExactly(0L);
        assertThat(released).as("the hold is let go with the request").hasValue(1);
    }

    private record Result(Map<String, Double> sums, Set<Long> leased) {}

    private static Inputs rows(Filter viewer) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < IDS.length; i++) {
            List<Double> v = new ArrayList<>();
            for (int s = 0; s < WIDTH; s++) {
                v.add(pnl(i, s));
            }
            rows.add(Map.of("ID", IDS[i], "BOOK", BOOKS[i], "PNL", v));
        }
        RowInputs.Delivery d = new RowInputs.Delivery(0, RowInputs.Order.NATURAL, 0, viewer == null ? Map.of() : Map.of("paths", viewer), true);
        return new RowInputs(new PathsEngine().descriptor(), Map.of("paths", rows), Map.of(), d, new RowInputs.Recorder(), null);
    }

    /** The same inputs from a host that may hand over its file. */
    private static Inputs offering(Inputs plain, Path file, AtomicInteger released) {
        return new Inputs() {
            @Override
            public Set<String> names() {
                return plain.names();
            }

            @Override
            public InputTable table(String name) {
                InputTable t = plain.table(name);
                return new InputTable() {
                    @Override
                    public String name() {
                        return t.name();
                    }

                    @Override
                    public boolean present() {
                        return t.present();
                    }

                    @Override
                    public Set<String> columns() {
                        return t.columns();
                    }

                    @Override
                    public String stamp() {
                        return t.stamp();
                    }

                    @Override
                    public long rows() {
                        return t.rows();
                    }

                    @Override
                    public void scan(Scan scan, BatchSink sink) {
                        throw new AssertionError("a leased input is not scanned");
                    }

                    @Override
                    public void vectors(VectorScan scan, VectorSink sink) {
                        throw new AssertionError("a leased input is not read");
                    }

                    @Override
                    public Optional<MappedInput> mapped(List<String> columns) {
                        Map<String, String> fields = new LinkedHashMap<>(Map.of("ID", "$id", "BOOK", "t:BOOK", "PNL", "v:PNL"));
                        return Optional.of(MappedInput.held(file, fields, released::incrementAndGet));
                    }

                    @Override
                    public boolean offers(GroupScan scan) {
                        return false;
                    }

                    @Override
                    public void groups(GroupScan scan, BatchSink sink) {
                        throw new AssertionError("not offered");
                    }
                };
            }

            @Override
            public InputTable table(String input, String table) {
                return plain.table(input, table);
            }
        };
    }

    private Result ask(String workerInputs, Inputs inputs, Path work) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(2);
        String named = System.getenv("DRISHTI_PYTHON");
        Files.createDirectories(work);
        try (Supervisor supervisor = new Supervisor(work.resolve("engines"), Supervisor.Os.current(), named == null || named.isBlank() ? "python3" : named);
                ArrowTableFiles.Root arrow = new ArrowTableFiles.Root(1 << 28)) {
            assertThat(supervisor.pythonVerdict()).as("DRISHTI_PYTHON must name a Python the workers can use").isNull();
            PathsEngine engine = new PathsEngine();
            Budget budget = new Budget(1 << 28);
            HostContext context = new HostContext(engine.descriptor(),
                    Params.options(engine.descriptor(), new LinkedHashMap<String, Object>(Map.of("worker-inputs", workerInputs))), work, Clock.systemUTC(), ex, budget,
                    Map.of(), s -> Optional.empty(), s -> new TreeMap<>(), supervisor.workersFor("tests-paths", work))
                    .tableFiles(new ArrowTableFiles(budget, work, "tests-paths", arrow));
            engine.init(context);
            engine.start();
            try (var session = engine.session(Snapshot.NONE, inputs, control())) {
                Answer a = session.ask(new Request("r1", List.of("paths"), new TreeMap<>(), null, "ann", 0, RequestClass.INTERACTIVE), control());
                Table t = a.table("paths");
                Map<String, Double> sums = new TreeMap<>();
                Set<Long> leased = new java.util.TreeSet<>();
                for (int i = 0; i < t.rows(); i++) {
                    sums.put(t.texts("BOOK")[i] + "/" + t.integers("SCENARIO")[i], t.numbers("SUM")[i]);
                    leased.add(t.integers("LEASED")[i]);
                }
                return new Result(sums, leased);
            } finally {
                engine.shutdown();
            }
        } finally {
            ex.shutdownNow();
        }
    }

    private static Control control() {
        return new Control() {
            @Override
            public boolean cancelled() {
                return false;
            }

            @Override
            public void check() throws EngineException {
            }

            @Override
            public Instant deadline() {
                return Instant.now().plusSeconds(120);
            }

            @Override
            public void progress(double fraction, String words) {
            }

            @Override
            public void interim(Answer answer) {
            }
        };
    }

    /** A file in the hot memory's form: {@code $id}, {@code t:} texts, {@code v:} vectors and their {@code l:} lengths. */
    private static void writeHot(Path file) throws IOException {
        try (BufferAllocator allocator = new RootAllocator();
                VarCharVector id = new VarCharVector("$id", allocator);
                VarCharVector book = new VarCharVector("t:BOOK", allocator);
                FixedSizeListVector pnl = FixedSizeListVector.empty("v:PNL", WIDTH, allocator);
                IntVector length = new IntVector("l:PNL", allocator)) {
            Float8Vector values = (Float8Vector) pnl.addOrGetVector(FieldType.nullable(new ArrowType.FloatingPoint(FloatingPointPrecision.DOUBLE))).getVector();
            id.allocateNew();
            book.allocateNew();
            pnl.allocateNew();
            length.allocateNew(IDS.length);
            for (int i = 0; i < IDS.length; i++) {
                id.setSafe(i, IDS[i].getBytes(StandardCharsets.UTF_8));
                book.setSafe(i, BOOKS[i].getBytes(StandardCharsets.UTF_8));
                pnl.setNotNull(i);
                for (int s = 0; s < WIDTH; s++) {
                    values.setSafe(i * WIDTH + s, pnl(i, s));
                }
                length.setSafe(i, WIDTH);
            }
            values.setValueCount(IDS.length * WIDTH);
            List<FieldVector> all = List.of(id, book, pnl, length);
            all.forEach(v -> v.setValueCount(IDS.length));
            try (VectorSchemaRoot root = new VectorSchemaRoot(all);
                    FileChannel out = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    ArrowFileWriter writer = new ArrowFileWriter(root, null, out)) {
                writer.start();
                writer.writeBatch();
                writer.end();
            }
        }
    }
}
