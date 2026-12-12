/*
 * Project Drishti · Any data. Any domain. One grammar.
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
package com.ash.drishtiplatform.engines.analytics;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.ash.drishtiplatform.api.analytics.preview.PivotProvider;
import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.api.analytics.preview.Viewer;
import com.ash.drishtiplatform.engines.analytics.cache.StateCache;
import com.ash.drishtiplatform.engines.analytics.core.PivotCore;
import com.ash.drishtiplatform.engines.analytics.scale.ChartAsk;
import com.ash.drishtiplatform.engines.analytics.sql.DuckDbExecutor;
import com.ash.drishtiplatform.engines.analytics.sql.TabularProvider;
import com.ash.drishtiplatform.engines.analytics.sql.TabularSource;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The scale benchmark of docs/admin/BENCHMARK.md (the server-side scale row): a pivot plus a thinned chart ask over a Parquet file of the
 * synthetic bench trades ({@code tools/bench/pivot_bench.py}'s generator), on the direct lake route. It runs only when
 * {@code -Ddrishti.bench.parquet=<file>} names the file (never in a normal test run); {@code -Ddrishti.bench.out=<file>} takes the report.
 * Time is wall time of the pivot and the chart ask, cold (first) and warm (median of 3); memory is the process's peak resident set
 * ({@code VmHWM}) and the Java heap's peak, so the figures say what the machine needed with a small {@code -Xmx}.
 */
@Tag("bench")
class ScaleBenchmark {

    private static final List<PivotProvider.Field> FIELDS = List.of(new PivotProvider.Field("TRADE_DATE", "date", "", ""),
            new PivotProvider.Field("REGION", "string", "", ""), new PivotProvider.Field("INSTRUMENT", "string", "", ""),
            new PivotProvider.Field("COUNTERPARTY", "string", "", ""), new PivotProvider.Field("NOTIONAL_USD", "number", "", ""),
            new PivotProvider.Field("PNL_1D", "number", "", ""));

    @Test
    void pivotAndThinnedChartAsk() throws Exception {
        String file = System.getProperty("drishti.bench.parquet");
        assumeTrue(file != null && !file.isBlank(), "set -Ddrishti.bench.parquet=<file> to run the scale benchmark");
        Path spill = Path.of(System.getProperty("drishti.bench.spill", file + ".spill"));
        Files.createDirectories(spill);
        DuckDbExecutor exec = new DuckDbExecutor(new DuckDbExecutor.Settings(2, Integer.getInteger("drishti.bench.threads", 4),
                Integer.getInteger("drishti.bench.duckdb-mb", 1024), spill.toString()));
        long rows = exec.query("SELECT count(*) FROM read_parquet('" + file + "')", List.of(), rs -> rs.next() ? rs.getLong(1) : 0L);
        TabularSource.Resolver lake = new TabularSource.Resolver() {
            public Map<String, String> sources(Viewer v) {
                return Map.of("bench", "Bench trades");
            }

            public boolean serves(String s) {
                return "bench".equals(s);
            }

            public TabularSource open(Viewer v, String s, String date) {
                return new TabularSource() {
                    public String id() { return "bench"; }
                    public String title() { return "Bench trades"; }
                    public List<PivotProvider.Field> fields() { return FIELDS; }
                    public int masked() { return 0; }
                    public String date() { return "2026-09-30"; }
                    public List<String> dates() { return List.of("2026-09-30"); }
                    public String version() { return "bench-v1"; }
                    public long rows() { return rows; }
                    public long bytes() { return -1; }
                    public Map<String, Object> notes() { return Map.of("route", "lake"); }
                    public Relation relation(DuckDbExecutor e) {
                        return new Relation("(SELECT TRADE_DATE, REGION, INSTRUMENT, COUNTERPARTY, NOTIONAL_USD, PNL_1D FROM read_parquet('" + file + "'))",
                                List.of(), null, List.of());
                    }
                };
            }
        };
        PivotCore core = new PivotCore(List.of(new TabularProvider(exec, lake)), StateCache.none(),
                new PivotCore.Settings(20_000, 5_000, 2_000, 1, 200, 1, 60, 500_000_000L));
        Viewer rita = Viewer.of("rita");
        Peak peak = new Peak();
        peak.start();
        List<String> out = new ArrayList<>();
        out.add("rows=" + rows + " file=" + Files.size(Path.of(file)) / 1_000_000 + "MB maxHeap=" + Runtime.getRuntime().maxMemory() / 1_000_000
                + "MB duckdbMb=" + Integer.getInteger("drishti.bench.duckdb-mb", 1024) + " threads=" + Integer.getInteger("drishti.bench.threads", 4));
        Map<String, Object> timeView = Map.of("source", "bench", "rows", List.of("TRADE_DATE"), "columns", List.of("REGION"),
                "values", List.of(Map.of("measure", "sum(NOTIONAL_USD)", "as", "N")));
        Map<String, Object> catView = Map.of("source", "bench", "rows", List.of("INSTRUMENT"),
                "values", List.of(Map.of("measure", "sum(NOTIONAL_USD)", "as", "N")));
        run(out, core, rita, "pivot only (TRADE_DATE x REGION)", timeView, null);
        run(out, core, rita, "line, budget 500", timeView, Map.of("kind", "line", "budget", 500));
        run(out, core, rita, "area, budget 500", timeView, Map.of("kind", "area", "budget", 500));
        run(out, core, rita, "pivot only (INSTRUMENT)", catView, null);
        run(out, core, rita, "bar, top 20 + other", catView, Map.of("kind", "bar", "topN", 20));
        peak.stop();
        out.add(String.format("peak: process resident (VmHWM) %d MB; Java heap used %d MB; Java heap committed %d MB", peak.rssMb(), peak.heapUsedMb,
                peak.heapCommittedMb));
        String report = String.join("\n", out);
        System.out.println("SCALE-BENCH\n" + report);
        String to = System.getProperty("drishti.bench.out");
        if (to != null) {
            Files.writeString(Path.of(to), report + "\n");
        }
        exec.close();
    }

    @SuppressWarnings("unchecked")
    private static void run(List<String> out, PivotCore core, Viewer v, String name, Map<String, Object> view, Map<String, Object> chart) {
        long[] ms = new long[4];
        Map<String, Object> last = null;
        for (int i = 0; i < ms.length; i++) {
            long t = System.nanoTime();
            Map<String, Object> a = core.query(v, PivotView.parse(view));
            last = chart == null ? a : ChartAsk.of(a, chart);
            ms[i] = (System.nanoTime() - t) / 1_000_000;
            if (i == 0 && chart == null) {
                last = a;
            }
        }
        long[] warm = {ms[1], ms[2], ms[3]};
        java.util.Arrays.sort(warm);
        Map<String, Object> info = new LinkedHashMap<>();
        if (chart == null) {
            info.put("cells", last.get("cellCount"));
            info.put("rowsRead", ((Map<String, Object>) last.get("computed")).get("rowsRead"));
        } else {
            info.put("marks", last.get("marks"));
        }
        out.add(String.format("%-34s cold %6d ms  warm median %6d ms  %s", name, ms[0], warm[1], info));
    }

    /** Samples the Java heap and reads the process's peak resident set at the end. */
    private static final class Peak implements Runnable {
        volatile boolean on = true;
        long heapUsedMb;
        long heapCommittedMb;
        Thread t;

        void start() {
            t = new Thread(this, "bench-peak");
            t.setDaemon(true);
            t.start();
        }

        void stop() throws InterruptedException {
            on = false;
            t.join();
        }

        @Override
        public void run() {
            while (on) {
                long used = 0;
                long com = 0;
                for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
                    if (p.getType() == MemoryType.HEAP) {
                        used += p.getUsage().getUsed();
                        com += p.getUsage().getCommitted();
                    }
                }
                heapUsedMb = Math.max(heapUsedMb, used / 1_000_000);
                heapCommittedMb = Math.max(heapCommittedMb, com / 1_000_000);
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }

        long rssMb() throws java.io.IOException {
            for (String l : Files.readAllLines(Path.of("/proc/self/status"))) {
                if (l.startsWith("VmHWM:")) {
                    return Long.parseLong(l.replaceAll("[^0-9]", "")) / 1024;
                }
            }
            return -1;
        }
    }
}
