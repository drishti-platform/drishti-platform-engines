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

import static com.ash.drishtiplatform.engines.analytics.PivotCoreTest.cells;
import static com.ash.drishtiplatform.engines.analytics.PivotCoreTest.val;
import static com.ash.drishtiplatform.engines.analytics.PivotCoreTest.view;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ash.drishtiplatform.api.analytics.AggFunction;
import com.ash.drishtiplatform.api.analytics.Batch;
import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.api.analytics.preview.Viewer;
import com.ash.drishtiplatform.engines.analytics.cache.StateCache;
import com.ash.drishtiplatform.engines.analytics.core.PivotCore;
import com.ash.drishtiplatform.engines.analytics.functions.Functions;
import com.ash.drishtiplatform.engines.analytics.functions.SqlForm;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * {@code first(x by o)} / {@code last(x by o)}: the x of the row with the smallest / largest order value in each cell. Every cell of a
 * GROUPING SETS answer (the SQL route) equals the same function fed the cell's own rows (the row route) and a naive ordered query; equal
 * orders give the smaller x (the fixture has dozens of ties: 2,000 rows over 280 dates); a null order or value is ignored; a call without
 * {@code by} is refused in words.
 */
@Tag("kernel")
class FirstLastTest {

    final PivotFixture fx = new PivotFixture(2_000, StateCache.lru(64L << 20), PivotCore.Settings.defaults());
    final Viewer rita = Viewer.of("rita");

    @AfterEach
    void close() {
        fx.close();
    }

    @Test
    void theSyntaxIsWrittenWithBy() {
        AggFunction<Object> f = Functions.parse("first(PNL by TRADE_DATE)", null, fx.provider).fn();
        assertThat(f.name()).isEqualTo("first");
        assertThat(f.inputs()).isEqualTo(2);
        assertThat(SqlForm.has(f)).isTrue();
        assertThat(Functions.parse("LAST( PNL  BY  TRADE_DATE )", null, fx.provider).id()).isEqualTo("last(PNL by TRADE_DATE)");
    }

    @Test
    void withoutByItIsRefusedInWords() {
        for (String text : List.of("first(PNL)", "last(PNL)", "first(PNL, TRADE_DATE)", "last()", "first(PNL by)")) {
            assertThatThrownBy(() -> Functions.parse(text, null, fx.provider)).as(text).hasMessageContaining("needs an order")
                    .hasMessageContaining("by");
        }
        assertThatThrownBy(() -> fx.core.query(rita, PivotView.parse(view("rows", List.of("REGION"), "values", List.of("first(PNL)")))))
                .hasMessageContaining("first(MTM by TRADE_DATE)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyCellEqualsTheRowRouteAndANaiveOrderedQuery() {
        Map<String, Object> a = fx.core.query(rita, PivotView.parse(view("rows", List.of("REGION", "DESK"), "columns", List.of("CCY"),
                "values", List.of("first(PNL by TRADE_DATE)", "last(PNL by TRADE_DATE)"), "expandTo", Map.of("rows", 2))));
        AggFunction<Object> first = Functions.builtIn("first", List.of("PNL", "TRADE_DATE"), List.of()).orElseThrow();
        AggFunction<Object> last = Functions.builtIn("last", List.of("PNL", "TRADE_DATE"), List.of()).orElseThrow();
        int checked = 0;
        int ties = 0;
        for (Map<String, Object> cell : cells(a).values()) {
            Map<String, String> coords = (Map<String, String>) cell.get("coords");
            List<String> where = new ArrayList<>();
            List<Object> params = new ArrayList<>();
            coords.forEach((k, v) -> {
                where.add(k + " = ?");
                params.add(v);
            });
            String w = (where.isEmpty() ? " WHERE " : " WHERE " + String.join(" AND ", where) + " AND ") + "PNL IS NOT NULL";
            Double naiveFirst = fx.scalar("SELECT PNL FROM trades" + w + " ORDER BY TRADE_DATE, PNL LIMIT 1", params.toArray());
            Double naiveLast = fx.scalar("SELECT PNL FROM trades" + w + " ORDER BY TRADE_DATE DESC, PNL LIMIT 1", params.toArray());
            // the row route: the cell's own rows, in the order the table holds them, in one batch and in two merged parts
            List<String[]> rows = fx.exec.query("SELECT CAST(PNL AS VARCHAR), TRADE_DATE FROM trades" + w, params, rs -> {
                List<String[]> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new String[] {rs.getString(1), rs.getString(2)});
                }
                return out;
            });
            assertThat(val(cell, "first(PNL by TRADE_DATE)")).as("first " + coords).isEqualTo(naiveFirst);
            assertThat(val(cell, "last(PNL by TRADE_DATE)")).as("last " + coords).isEqualTo(naiveLast);
            assertThat(fed(first, rows)).as("row first " + coords).isEqualTo(naiveFirst);
            assertThat(fed(last, rows)).as("row last " + coords).isEqualTo(naiveLast);
            ties += rows.stream().map(r -> r[1]).distinct().count() < rows.size() ? 1 : 0;
            checked++;
        }
        assertThat(checked).isGreaterThan(60);
        assertThat(ties).as("cells with equal dates").isGreaterThan(20);
    }

    private static Double fed(AggFunction<Object> f, List<String[]> rows) {
        int half = rows.size() / 2;
        Object s = merge(f, rows.subList(0, half), rows.subList(half, rows.size()));
        return f.finish(s);
    }

    private static Object merge(AggFunction<Object> f, List<String[]> a, List<String[]> b) {
        return f.merge(f.add(f.start(), batch(a)), f.add(f.start(), batch(b)));
    }

    private static Batch batch(List<String[]> rows) {
        String[] v = new String[rows.size()];
        String[] o = new String[rows.size()];
        for (int i = 0; i < v.length; i++) {
            v[i] = rows.get(i)[0];
            o[i] = rows.get(i)[1];
        }
        return new Batch(v.length, new Object[] {v, o});
    }
}
