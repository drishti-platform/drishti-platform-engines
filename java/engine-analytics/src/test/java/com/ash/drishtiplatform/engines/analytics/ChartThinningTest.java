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

import static org.assertj.core.api.Assertions.assertThat;

import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.api.analytics.preview.Viewer;
import com.ash.drishtiplatform.engines.analytics.cache.StateCache;
import com.ash.drishtiplatform.engines.analytics.core.PivotCore;
import com.ash.drishtiplatform.engines.analytics.scale.ChartAsk;
import com.ash.drishtiplatform.engines.analytics.scale.ChartThinning;
import com.ash.drishtiplatform.engines.analytics.scale.CutOrder;
import com.ash.drishtiplatform.engines.analytics.scale.ScaleMarks;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Server-side chart thinning, honest partial marks and the fixed order of a cut (i10b item 8, W8d). */
@Tag("kernel")
class ChartThinningTest {

    private static double[][] wave(int n) {
        double[] x = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = i;
            y[i] = Math.sin(i / 200.0) * 100 + (i == n / 2 ? 900 : 0);      // one spike the thinning must keep
        }
        return new double[][] {x, y};
    }

    @Test
    void lttbKeepsTheEndsTheSpikeAndTheBudgetAndIsDeterministic() {
        double[][] w = wave(100_000);
        int[] a = ChartThinning.lttb(w[0], w[1], 1_000);
        int[] b = ChartThinning.lttb(w[0], w[1], 1_000);
        assertThat(a).isEqualTo(b).hasSize(1_000);
        assertThat(a[0]).isZero();
        assertThat(a[a.length - 1]).isEqualTo(99_999);
        assertThat(Arrays.stream(a).boxed().toList()).isSorted().doesNotHaveDuplicates().contains(50_000);
    }

    @Test
    void minMaxKeepsTheEnvelope() {
        double[][] w = wave(100_000);
        int[] k = ChartThinning.minMax(w[0], w[1], 1_000);
        assertThat(k.length).isLessThanOrEqualTo(1_000);
        double[] y = ChartThinning.take(w[1], k);
        assertThat(Arrays.stream(y).max().getAsDouble()).isEqualTo(Arrays.stream(w[1]).max().getAsDouble());
        assertThat(Arrays.stream(y).min().getAsDouble()).isEqualTo(Arrays.stream(w[1]).min().getAsDouble());
        assertThat(k[0]).isZero();
        assertThat(k[k.length - 1]).isEqualTo(99_999);
        assertThat(Arrays.stream(k).boxed().toList()).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void aSeriesWithinItsBudgetIsReturnedWhole() {
        double[][] w = wave(500);
        assertThat(ChartThinning.lttb(w[0], w[1], 2_000)).hasSize(500);
        assertThat(ChartThinning.minMax(w[0], w[1], 500)).hasSize(500);
    }

    @Test
    void topNIsDeterministicWithTiesByLabel() {
        String[] l = {"b", "a", "c", "d"};
        double[] v = {5, 5, -9, 1};
        assertThat(ChartThinning.topN(l, v, 3)).containsExactly(2, 1, 0);
        assertThat(ChartThinning.topN(l, v, 10)).hasSize(4);
    }

    @Test
    void theMarksSayWhatWasCutAndWhy() {
        Map<String, Object> none = ScaleMarks.of().toMap();
        assertThat(none).containsEntry("partial", false).containsEntry("thinned", false);
        Map<String, Object> m = ScaleMarks.of().cut(ScaleMarks.Partial.rowCap(10_000, 25_000, "rows")).order(CutOrder.WORDS)
                .series(new ChartThinning.Thinned(100_000, 2_000, "lttb", ChartThinning.rule("lttb", 100_000, 2_000))).toMap();
        assertThat(m).containsEntry("partial", true).containsEntry("cap", 10_000L).containsEntry("rowsSeen", 25_000L)
                .containsEntry("reason", "row-cap").containsEntry("thinned", true).containsEntry("thinnedIn", 100_000L)
                .containsEntry("thinnedOut", 2_000L).containsEntry("method", "lttb").containsEntry("order", CutOrder.WORDS);
        assertThat((String) m.get("cut")).contains("only the first 10000 of 25000 rows");
        assertThat((String) ScaleMarks.of().cut(ScaleMarks.Partial.timeBudget(500, 40, 90, "rows")).toMap().get("why")).contains("500 ms");
    }

    @Test
    void theNamesAreOneListAndToMapWritesOnlyThose() {
        Map<String, Object> all = ScaleMarks.of().cut(ScaleMarks.Partial.rowCap(10, 20, "rows")).order("o").asOf("2026-12-10")
                .staleSince(java.time.Instant.ofEpochMilli(1_700_000_000_000L)).count(7).highlighted(List.of("a")).series(
                        new ChartThinning.Thinned(100, 10, "lttb", "r")).toMap();
        assertThat(all.keySet()).containsExactlyInAnyOrderElementsOf(ScaleMarks.Names.ALL);
        assertThat(ScaleMarks.Names.ALL).hasSize(16).doesNotHaveDuplicates();
    }

    @Test
    void asOfStaleSinceCountAndHighlightedAreWrittenOnlyWhenKnown() {
        Map<String, Object> bare = ScaleMarks.of().toMap();
        assertThat(bare).doesNotContainKeys("asOf", "staleSince", "count", "highlighted");
        assertThat(ScaleMarks.of().asOf(" ").staleSince(null).highlighted(List.of()).toMap()).doesNotContainKeys("asOf", "staleSince", "highlighted");
        Map<String, Object> m = ScaleMarks.of().asOf("2026-12-10").staleSince(java.time.Instant.ofEpochMilli(5_000L)).count(0).highlighted(List.of("EMEA")).toMap();
        assertThat(m).containsEntry("asOf", "2026-12-10").containsEntry("staleSince", 5_000L).containsEntry("count", 0L).containsEntry("highlighted", List.of("EMEA"));
        Map<String, Object> later = new java.util.LinkedHashMap<>(bare);
        ScaleMarks.stampStale(later, java.time.Instant.ofEpochMilli(9L));
        assertThat(later).containsEntry("staleSince", 9L);
        ScaleMarks.stampStale(later, null);
        assertThat(later).containsEntry("staleSince", 9L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aChartCountsTheRowsAfterTheFiltersAndNamesTheHighlightedMarks() {
        try (PivotFixture fx = new PivotFixture(2_000, StateCache.none(), PivotCore.Settings.defaults())) {
            Map<String, Object> base = Map.of("source", "trades", "rows", List.of("REGION"), "values", List.of(Map.of("measure", "sum(NOTIONAL)", "as", "N")));
            Map<String, Object> answer = fx.core.query(Viewer.of("rita"), PivotView.parse(base));
            Map<String, Object> marks = (Map<String, Object>) ChartAsk.of(answer, Map.of("kind", "bar", "highlight", List.of("EMEA", "nowhere"))).get("marks");
            assertThat(marks).containsEntry("count", 2_000L).containsEntry("highlighted", List.of("EMEA"));
            assertThat(((Map<String, Object>) ChartAsk.of(answer, Map.of("kind", "bar")).get("marks"))).doesNotContainKey("highlighted");
            assertThat(marks.get("asOf") == null || marks.get("asOf") instanceof String).isTrue();
            // a filter leaves fewer rows, and the count is the server's
            Map<String, Object> filtered = new java.util.LinkedHashMap<>(base);
            filtered.put("filters", Map.of("REGION", Map.of("in", List.of("EMEA"))));
            Map<String, Object> fa = fx.core.query(Viewer.of("rita"), PivotView.parse(filtered));
            long n = ((Number) ((Map<String, Object>) ChartAsk.of(fa, Map.of("kind", "bar")).get("marks")).get("count")).longValue();
            assertThat(n).isBetween(1L, 1_999L);
        }
    }

    @Test
    void theFixedOrderPutsNullsLastAndIsStable() {
        List<List<Object>> rows = new ArrayList<>(List.of(Arrays.asList("b", 2), Arrays.asList(null, 1), Arrays.asList("a", 9), Arrays.asList("a", 3)));
        rows.sort(CutOrder.rows());
        assertThat(rows).containsExactly(Arrays.asList("a", 3), Arrays.asList("a", 9), Arrays.asList("b", 2), Arrays.asList(null, 1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyVisualKindThinsThroughOneAsk() {
        try (PivotFixture fx = new PivotFixture(2_000, StateCache.none(), PivotCore.Settings.defaults())) {
            Map<String, Object> view = Map.of("source", "trades", "rows", List.of("TRADE_DATE"), "columns", List.of("REGION"),
                    "values", List.of(Map.of("measure", "sum(NOTIONAL)", "as", "N")));
            Map<String, Object> answer = fx.core.query(Viewer.of("rita"), PivotView.parse(view));
            // a line over a budget of 20: thinned by LTTB, each region's series on its own
            Map<String, Object> line = ChartAsk.of(answer, Map.of("kind", "line", "budget", 20));
            List<Map<String, Object>> series = (List<Map<String, Object>>) line.get("series");
            assertThat(series).hasSize(3);
            for (Map<String, Object> s : series) {
                assertThat(((List<?>) s.get("x")).size()).isLessThanOrEqualTo(20);
            }
            Map<String, Object> marks = (Map<String, Object>) line.get("marks");
            assertThat(marks).containsEntry("thinned", true).containsEntry("method", "lttb");
            assertThat(ChartAsk.of(answer, Map.of("kind", "line", "budget", 20))).isEqualTo(line);      // the same on every ask
            assertThat(((Map<String, Object>) ChartAsk.of(answer, Map.of("kind", "area", "budget", 20)).get("marks"))).containsEntry("method", "minmax");
            // a bar: the top 5 dates and one "other" that adds up (sum is additive)
            Map<String, Object> bar = ChartAsk.of(answer, Map.of("kind", "bar", "topN", 5));
            assertThat(((List<?>) bar.get("x")).toString()).endsWith("other]");
            assertThat((List<?>) bar.get("x")).hasSize(6);
            assertThat(((Map<String, Object>) bar.get("marks"))).containsEntry("method", "top-n").containsEntry("thinned", true);
            Map<String, Object> whole = ChartAsk.of(answer, Map.of("kind", "bar", "topN", 1_000));
            assertThat(sum(bar)).isCloseTo(sum(whole), org.assertj.core.data.Offset.offset(1e-6));      // "other" holds exactly what was cut
            // a pie within its topN is not thinned
            Map<String, Object> pie = ChartAsk.of(answer, Map.of("kind", "pie", "topN", 1_000));
            assertThat(((Map<String, Object>) pie.get("marks"))).containsEntry("thinned", false);
            assertThat(pie).doesNotContainKey("other");
        }
    }

    @Test
    void aDrillCutIsInOneFixedOrderSoPagesAreStable() {
        try (PivotFixture fx = new PivotFixture(2_000, StateCache.none(), PivotCore.Settings.defaults())) {
            PivotView view = PivotView.parse(Map.of("source", "trades", "rows", List.of("REGION"),
                    "values", List.of(Map.of("measure", "sum(NOTIONAL)", "as", "N"))));
            Map<String, String> cell = Map.of("REGION", "EMEA");
            var whole = fx.core.drill(Viewer.of("rita"), view, cell, 0, 10_000);
            var page2 = fx.core.drill(Viewer.of("rita"), view, cell, 100, 50);
            assertThat(whole.rows()).isSortedAccordingTo(CutOrder.rows());
            assertThat(page2.rows()).isEqualTo(whole.rows().subList(100, 150));
            assertThat(fx.core.drill(Viewer.of("rita"), view, cell, 100, 50).rows()).isEqualTo(page2.rows());
        }
    }

    @SuppressWarnings("unchecked")
    private static double sum(Map<String, Object> chart) {
        double t = 0;
        for (Map<String, Object> s : (List<Map<String, Object>>) chart.get("series")) {
            for (Object v : (List<?>) s.get("y")) {
                t += v instanceof Number n ? n.doubleValue() : 0;
            }
        }
        return t;
    }
}
