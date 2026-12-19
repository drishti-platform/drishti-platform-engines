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

import com.ash.drishtiplatform.api.analytics.Batch;
import com.ash.drishtiplatform.api.analytics.preview.PivotProvider;
import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.api.analytics.preview.Viewer;
import com.ash.drishtiplatform.engines.analytics.cache.StateCache;
import com.ash.drishtiplatform.engines.analytics.core.PivotCore;
import com.ash.drishtiplatform.engines.analytics.formula.FormulaFunction;
import com.ash.drishtiplatform.engines.analytics.functions.OncePerParent;
import com.ash.drishtiplatform.engines.analytics.rows.RowsProvider;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One rule for {@code sum_once} and {@code avg_once} in the rows path and the SQL path: a parent that carries two different values is a data
 * error, an empty figure whose note says so in the same words; and with one value per parent the figures are what they always were.
 */
@Tag("kernel")
class OncePerParentTest {

    private static Batch batch(String[] x, String[] p) {
        return new Batch(x.length, new Object[] {x, p});
    }

    private static Object fold(OncePerParent f, String[] x, String[] p) {
        return f.add(f.start(), batch(x, p));
    }

    /** The figure as it was written before the rule: Kahan over the parents in key order, one value per parent. */
    private static double reference(Map<String, Double> perParent, boolean avg) {
        double sum = 0;
        double c = 0;
        for (double v : new TreeMap<>(perParent).values()) {
            double y = v - c;
            double t = sum + y;
            c = (t - sum) - y;
            sum = t;
        }
        return avg ? sum / perParent.size() : sum;
    }

    @Test
    void oneValuePerParentGivesTheFiguresItAlwaysGave() {
        Random r = new Random(7);
        int n = 5_000;
        String[] x = new String[n];
        String[] p = new String[n];
        Map<String, Double> per = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            p[i] = "P" + r.nextInt(300);
            double v = per.computeIfAbsent(p[i], k -> Math.round(r.nextDouble() * 1e6) / 100.0);
            x[i] = Double.toString(v);
        }
        for (String name : List.of("sum_once", "avg_once", "count_once")) {
            OncePerParent f = new OncePerParent(name);
            Object s = fold(f, x, p);
            double want = "count_once".equals(name) ? per.size() : reference(per, "avg_once".equals(name));
            assertThat(f.finish(s)).as(name).isEqualTo(want);                       // to the bit
            assertThat(f.note(s)).isNull();
        }
    }

    @Test
    void aParentWithTwoValuesIsADataErrorWithTheSameWordsWhateverTheOrder() {
        String[] x = {"1", "2", "5", "5", "7", "9"};
        String[] p = {"A", "A", "B", "B", "C", "C"};
        for (String name : List.of("sum_once", "avg_once")) {
            OncePerParent f = new OncePerParent(name);
            Object s = fold(f, x, p);
            assertThat(f.finish(s)).isNull();
            assertThat(f.note(s)).isEqualTo(name + " needs one value per parent: 3 parents carry 5 values");
            List<Integer> order = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5));
            Collections.reverse(order);
            String[] rx = new String[6];
            String[] rp = new String[6];
            for (int i = 0; i < 6; i++) {
                rx[i] = x[order.get(i)];
                rp[i] = p[order.get(i)];
            }
            assertThat(f.note(fold(f, rx, rp))).isEqualTo(f.note(s));
            assertThat(f.encode(fold(f, rx, rp))).as("the state does not depend on the order").isEqualTo(f.encode(s));
        }
        OncePerParent one = new OncePerParent("sum_once");
        assertThat(one.note(fold(one, new String[] {"1", "2"}, new String[] {"A", "A"}))).isEqualTo("sum_once needs one value per parent: 1 parent carries 2 values");
        OncePerParent count = new OncePerParent("count_once");
        Object counted = fold(count, x, p);
        assertThat(count.finish(counted)).as("count_once counts parents, and their values do not matter").isEqualTo(3.0);
        assertThat(count.note(counted)).isNull();
    }

    @Test
    void mergeIsTheSameEitherWayWithOrWithoutAConflict() {
        OncePerParent f = new OncePerParent("sum_once");
        Object a = fold(f, new String[] {"1", "2"}, new String[] {"A", "B"});
        Object clean = fold(f, new String[] {"2", "4"}, new String[] {"B", "C"});
        Object dirty = fold(f, new String[] {"3", "4"}, new String[] {"B", "C"});
        assertThat(f.encode(f.merge(a, clean))).isEqualTo(f.encode(f.merge(clean, a)));
        assertThat(f.finish(f.merge(a, clean))).isEqualTo(7.0);
        assertThat(f.encode(f.merge(a, dirty))).isEqualTo(f.encode(f.merge(dirty, a)));
        assertThat(f.note(f.merge(a, dirty))).isEqualTo("sum_once needs one value per parent: 3 parents carry 4 values");
        assertThat(f.finish(f.merge(a, dirty))).isNull();
    }

    @Test
    void everyStateRoundTripsAndAStateOfBeforeTheRuleStillReads() {
        OncePerParent f = new OncePerParent("sum_once");
        Object clean = fold(f, new String[] {"1.5", "2.5"}, new String[] {"A", "B"});
        Object dirty = fold(f, new String[] {"1.5", "2.5", "3"}, new String[] {"A", "B", "B"});
        for (Object s : List.of(clean, dirty)) {
            Object back = f.decode(f.encode(s));
            assertThat(f.encode(back)).isEqualTo(f.encode(s));
            assertThat(f.finish(back)).isEqualTo(f.finish(s));
            assertThat(f.note(back)).isEqualTo(f.note(s));
        }
        Object counted = f.fromSql(new Object[] {9.0, 4L, 3L});
        assertThat(f.note(counted)).isEqualTo("sum_once needs one value per parent: 3 parents carry 4 values");
        Object back = f.decode(f.encode(counted));
        assertThat(f.note(back)).isEqualTo(f.note(counted));
        assertThat(f.finish(back)).isNull();
        byte[] before = "\u0001A\u00001.5\u0000B\u00002.5\u0000".getBytes(StandardCharsets.UTF_8);
        assertThat(f.finish(f.decode(before))).isEqualTo(4.0);
        assertThat(f.encode(f.decode(before))).isEqualTo(before);
    }

    // ---- the pivot, both paths ----------------------------------------------------------------------------------------------------

    private static final String[] MEASURES = {"sum_once(SALARY, CPTY)", "avg_once(SALARY, CPTY)", "sum_once(SALARY, CPTY) / distinct(CPTY)"};

    @SuppressWarnings("unchecked")
    private static Map<String, Object> grand(Map<String, Object> answer, String label) {
        Map<String, Map<String, Object>> cells = (Map<String, Map<String, Object>>) answer.get("cells");
        return cells.get("*|*");
    }

    private static PivotView view(String measure, List<String> rows) {
        return PivotView.parse(Map.of("source", "trades", "rows", rows, "expandTo", Map.of("rows", rows.size()),
                "values", List.of(Map.of("measure", measure, "as", "F"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bothPathsSayTheSameWordsInTheCellsNote() {
        try (PivotFixture fx = new PivotFixture(3_000, StateCache.none(), PivotCore.Settings.defaults())) {
            List<Object[]> rows = fx.exec.query("SELECT REGION, DESK, CCY, TRADE_DATE, NOTIONAL, PNL, CPTY, SALARY FROM trades ORDER BY rowid", List.of(), rs -> {
                List<Object[]> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5), rs.getObject(6),
                        rs.getString(7), rs.getObject(8)});
                }
                return out;
            });
            List<PivotProvider.Field> fields = List.of(new PivotProvider.Field("REGION", "string", "", ""), new PivotProvider.Field("DESK", "string", "", ""),
                    new PivotProvider.Field("CCY", "string", "", ""), new PivotProvider.Field("TRADE_DATE", "date", "", ""),
                    new PivotProvider.Field("NOTIONAL", "number", "", ""), new PivotProvider.Field("PNL", "number", "", ""),
                    new PivotProvider.Field("CPTY", "string", "", ""), new PivotProvider.Field("SALARY", "number", "", ""));
            PivotCore mem = new PivotCore(List.of(new RowsProvider("trades", "Trades", fields, rows)), StateCache.none(), PivotCore.Settings.defaults());
            for (String m : MEASURES) {
                for (PivotCore core : List.of(fx.core, mem)) {
                    Map<String, Object> answer = core.query(Viewer.of("rita"), view(m, List.of("REGION", "DESK")));
                    Map<String, Map<String, Object>> cells = (Map<String, Map<String, Object>>) answer.get("cells");
                    assertThat(cells).isNotEmpty();
                    cells.forEach((key, cell) -> {
                        Map<String, Object> values = (Map<String, Object>) cell.get("values");
                        Map<String, String> notes = (Map<String, String>) cell.getOrDefault("notes", Map.of());
                        assertThat(values.get("F")).as(m + " " + key).isNull();
                        assertThat(notes.get("F")).as(m + " " + key).matches(
                                "(sum|avg)_once needs one value per parent: \\d+ parents? carr(y|ies) \\d+ values");
                    });
                }
                String viaSql = (String) ((Map<String, Object>) grand(fx.core.query(Viewer.of("rita"), view(m, List.of())), "F").get("notes")).get("F");
                String viaRows = (String) ((Map<String, Object>) grand(mem.query(Viewer.of("rita"), view(m, List.of())), "F").get("notes")).get("F");
                assertThat(viaSql).as(m).isEqualTo(viaRows);
            }
            Map<String, Object> once = grand(fx.core.query(Viewer.of("rita"), view("count_once(SALARY, CPTY)", List.of())), "F");
            Map<String, Object> onceRows = grand(mem.query(Viewer.of("rita"), view("count_once(SALARY, CPTY)", List.of())), "F");
            assertThat(((Map<String, Object>) once.get("values")).get("F")).isEqualTo(((Map<String, Object>) onceRows.get("values")).get("F"));
            assertThat(once.get("notes")).isNull();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFormulaAroundAOnceFunctionCarriesTheNote() {
        FormulaFunction f = FormulaFunction.of("sum_once(SALARY, CPTY) / distinct(CPTY)");
        Object s = f.add(f.start(), new Batch(3, new Object[] {new String[] {"1", "2", "3"}, new String[] {"A", "A", "B"}, new String[] {"A", "A", "B"}}));
        assertThat(f.finish(s)).isNull();
        assertThat(f.note(s)).isEqualTo("sum_once needs one value per parent: 2 parents carry 3 values");
    }
}
