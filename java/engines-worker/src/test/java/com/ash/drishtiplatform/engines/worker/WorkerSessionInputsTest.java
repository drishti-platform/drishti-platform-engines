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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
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

    @TempDir Path dir;

    /** The positions of one date: ids, their books, and each row's P&L vector (null: the row has none). */
    private record Data(String[] ids, String[] books, double[][] pnl) {

        Data slice(int from, int to) {
            return new Data(Arrays.copyOfRange(ids, from, to), Arrays.copyOfRange(books, from, to), Arrays.copyOfRange(pnl, from, to));
        }

        int width() {
            return Arrays.stream(pnl).mapToInt(v -> v == null ? 0 : v.length).max().orElse(0);
        }
    }

    private record Result(Map<String, Double> sums, Map<String, Long> lengths, Set<Long> leased) {}

    /** Ragged lengths and a row with no vector. */
    private static Data small() {
        String[] books = {"A", "B", "A", "B", "A"};
        int[] lengths = {3, 2, -1, 1, 2};
        double[][] pnl = new double[books.length][];
        String[] ids = new String[books.length];
        for (int i = 0; i < books.length; i++) {
            ids[i] = "p" + i;
            if (lengths[i] >= 0) {
                pnl[i] = new double[lengths[i]];
                for (int s = 0; s < lengths[i]; s++) {
                    pnl[i][s] = (i + 1) * 0.1 + s * 100.3;
                }
            }
        }
        return new Data(ids, books, pnl);
    }

    @Test
    void leasedAndWrittenInputsSumTheSameAsJava() throws Exception {
        Map<String, Long> lengths = sameEveryWay(small(), "A");
        assertThat(lengths).as("the lengths of a book's rows added up, -1 included").isEqualTo(Map.of("A", 4L, "B", 3L));
    }

    /** Three dates leased, one file each and of different widths, sum as the same rows written, to the bit. */
    @Test
    void threeDatesWithAVectorAreWrittenAndSumTheSame() throws Exception {
        Data data = small();
        List<Data> dates = List.of(data.slice(0, 2), data.slice(2, 4), data.slice(4, 5));
        List<Path> hot = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            hot.add(dir.resolve("paths-" + i + ".arrow"));
            writeHot(hot.get(i), dates.get(i));
        }
        AtomicInteger released = new AtomicInteger();
        Result written = ask("files", rows(data, null), dir.resolve("w3"));
        Result leased = ask("mapped", offering(rows(data, null), hot, released), dir.resolve("l3"));
        assertThat(leased.sums()).isEqualTo(written.sums()).isEqualTo(javaSum(rows(data, null)));
        assertThat(leased.lengths()).isEqualTo(written.lengths());
        assertThat(leased.leased()).as("the vectors of several dates are written, not read in place").containsExactly(0L);
        assertThat(released).as("every date's hold is let go").hasValue(3);
    }

    /**
     * The same over the Banking P&L vectors at 10,000 positions (their book is the desk). {@code DRISHTI_PNL_VECTORS} names the folder of the
     * date's {@code .jsonl.gz} files: the benchmark generator of the banking repository with {@code --kinds pnl-vector --positions 10000
     * --dates <one> --desks 5}, its tar unpacked. Run before the release tag: without the folder the test is reported as skipped.
     */
    @Test
    void bankingPnlVectorsAtTenThousandPositions() throws Exception {
        String folder = System.getenv("DRISHTI_PNL_VECTORS");
        assumeTrue(folder != null && !folder.isBlank(), "DRISHTI_PNL_VECTORS is not set");
        Data data = banking(Path.of(folder));
        assertThat(data.ids()).hasSizeGreaterThanOrEqualTo(10_000);
        sameEveryWay(data, data.books()[0]);
    }

    private static Data banking(Path folder) throws IOException {
        List<String> ids = new ArrayList<>();
        List<String> books = new ArrayList<>();
        List<double[]> pnl = new ArrayList<>();
        ObjectMapper json = new ObjectMapper();
        List<Path> files;
        try (var walk = Files.walk(folder)) {
            files = walk.filter(p -> p.getFileName().toString().endsWith(".jsonl.gz")).sorted().toList();
        }
        for (Path f : files) {
            try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8))) {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    JsonNode row = json.readTree(line);
                    ids.add(row.get("VECTOR_ID").asText());
                    books.add(row.get("DESK").asText());
                    JsonNode v = row.get("PNL");
                    double[] values = new double[v.size()];
                    for (int i = 0; i < values.length; i++) {
                        values[i] = v.get(i).asDouble();
                    }
                    pnl.add(values);
                }
            }
        }
        return new Data(ids.toArray(String[]::new), books.toArray(String[]::new), pnl.toArray(double[][]::new));
    }

    /** Written, read in place, and written for a caller limited to {@code book}: each equals Java's sum of the host's own rows. */
    private Map<String, Long> sameEveryWay(Data data, String book) throws Exception {
        Path hot = dir.resolve("paths.arrow");
        writeHot(hot, data);
        AtomicInteger released = new AtomicInteger();

        Result written = ask("files", rows(data, null), dir.resolve("w"));
        Result leased = ask("mapped", offering(rows(data, null), List.of(hot), released), dir.resolve("l"));
        Result ruled = ask("mapped", rows(data, new Filter.Eq("BOOK", book)), dir.resolve("r"));

        Map<String, Double> all = javaSum(rows(data, null));
        Map<String, Double> mine = javaSum(rows(data, new Filter.Eq("BOOK", book)));
        assertThat(mine).isNotEmpty().hasSizeLessThan(all.size());
        assertThat(written.sums()).isEqualTo(all);
        assertThat(leased.sums()).isEqualTo(all);
        assertThat(ruled.sums()).isEqualTo(mine);
        assertThat(leased.lengths()).isEqualTo(written.lengths());
        assertThat(ruled.lengths()).isEqualTo(Map.of(book, written.lengths().get(book)));
        assertThat(written.leased()).containsExactly(0L);
        assertThat(leased.leased()).as("the worker was given a lease").containsExactly(1L);
        assertThat(ruled.leased()).as("no lease for a caller with a row rule").containsExactly(0L);
        assertThat(released).as("the hold is let go with the request").hasValue(1);
        return written.lengths();
    }

    /** Java's sum per book and scenario over the rows the host gives this caller. */
    private static Map<String, Double> javaSum(Inputs inputs) throws EngineException {
        Map<String, double[]> sums = new TreeMap<>();
        Map<String, Integer> widths = new TreeMap<>();
        int[] width = {0};
        inputs.table("paths").vectors(new VectorScan("PNL", List.of("BOOK"), Filter.ALL), (id, values, length, texts) -> {
            width[0] = Math.max(width[0], length);
            double[] sum = sums.computeIfAbsent(texts[0], b -> new double[16]);
            if (length > sum.length) {
                sum = Arrays.copyOf(sum, length);
                sums.put(texts[0], sum);
            }
            for (int s = 0; s < length; s++) {
                sum[s] += values[s];
            }
        });
        Map<String, Double> out = new TreeMap<>();
        sums.forEach((book, sum) -> {
            for (int s = 0; s < width[0]; s++) {
                out.put(book + "/" + s, s < sum.length ? sum[s] : 0.0);
            }
        });
        return out;
    }

    private static Inputs rows(Data data, Filter viewer) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < data.ids().length; i++) {
            Map<String, Object> row = new LinkedHashMap<>(Map.of("ID", data.ids()[i], "BOOK", data.books()[i]));
            if (data.pnl()[i] != null) {
                row.put("PNL", Arrays.stream(data.pnl()[i]).boxed().toList());
            }
            rows.add(row);
        }
        RowInputs.Delivery d = new RowInputs.Delivery(0, RowInputs.Order.NATURAL, 0, viewer == null ? Map.of() : Map.of("paths", viewer), true);
        return new RowInputs(new PathsEngine().descriptor(), Map.of("paths", rows), Map.of(), d, new RowInputs.Recorder(), null);
    }

    /** The same inputs from a host that may hand over its file. */
    private static Inputs offering(Inputs plain, List<Path> files, AtomicInteger released) {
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
                    public void scan(Scan scan, BatchSink sink) throws EngineException {
                        if (files.size() == 1) {
                            throw new AssertionError("a leased input is not scanned");
                        }
                        t.scan(scan, sink);                                    // several dates with a vector: the worker writes them
                    }

                    @Override
                    public void vectors(VectorScan scan, VectorSink sink) throws EngineException {
                        if (files.size() == 1) {
                            throw new AssertionError("a leased input is not read");
                        }
                        t.vectors(scan, sink);
                    }

                    @Override
                    public Optional<MappedInput> mapped(List<String> columns) {
                        Map<String, String> fields = new LinkedHashMap<>(Map.of("ID", "$id", "BOOK", "t:BOOK", "PNL", "v:PNL"));
                        List<MappedInput> each = files.stream().map(f -> MappedInput.held(f, fields, released::incrementAndGet)).toList();
                        return Optional.of(each.size() == 1 ? each.get(0) : MappedInput.several(each));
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
                Map<String, Long> lengths = new TreeMap<>();
                Set<Long> leased = new java.util.TreeSet<>();
                for (int i = 0; i < t.rows(); i++) {
                    sums.put(t.texts("BOOK")[i] + "/" + t.integers("SCENARIO")[i], t.numbers("SUM")[i]);
                    lengths.put(t.texts("BOOK")[i], t.integers("LENGTHS")[i]);
                    leased.add(t.integers("LEASED")[i]);
                }
                return new Result(sums, lengths, leased);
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
    private static void writeHot(Path file, Data data) throws IOException {
        int width = data.width();
        int rows = data.ids().length;
        try (BufferAllocator allocator = new RootAllocator();
                VarCharVector id = new VarCharVector("$id", allocator);
                VarCharVector book = new VarCharVector("t:BOOK", allocator);
                FixedSizeListVector pnl = FixedSizeListVector.empty("v:PNL", width, allocator);
                IntVector length = new IntVector("l:PNL", allocator)) {
            Float8Vector values = (Float8Vector) pnl.addOrGetVector(FieldType.nullable(new ArrowType.FloatingPoint(FloatingPointPrecision.DOUBLE))).getVector();
            id.allocateNew();
            book.allocateNew();
            pnl.allocateNew();
            length.allocateNew(rows);
            for (int i = 0; i < rows; i++) {
                double[] v = data.pnl()[i];
                id.setSafe(i, data.ids()[i].getBytes(StandardCharsets.UTF_8));
                book.setSafe(i, data.books()[i].getBytes(StandardCharsets.UTF_8));
                if (v == null) {
                    pnl.setNull(i);
                } else {
                    pnl.setNotNull(i);
                }
                for (int s = 0; s < width; s++) {                            // padded with zeros to the widest, as the host builds it
                    values.setSafe(i * width + s, v != null && s < v.length ? v[s] : 0.0);
                }
                length.setSafe(i, v == null ? -1 : v.length);
            }
            values.setValueCount(rows * width);
            List<FieldVector> all = List.of(id, book, pnl, length);
            all.forEach(v -> v.setValueCount(rows));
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
