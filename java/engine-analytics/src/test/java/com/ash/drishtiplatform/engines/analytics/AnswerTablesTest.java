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

import com.ash.drishtiplatform.api.analytics.preview.CellKey;
import com.ash.drishtiplatform.api.analytics.preview.PivotProvider;
import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.api.analytics.preview.Viewer;
import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.engines.analytics.cache.StateCache;
import com.ash.drishtiplatform.engines.analytics.core.PivotCore;
import com.ash.drishtiplatform.engines.analytics.rows.RowsProvider;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The Others member of a top N is written (others) in every output, and read back from a {@code cell}. */
@Tag("kernel")
class AnswerTablesTest {

    private static Map<String, Object> top1() {
        List<PivotProvider.Field> fields = List.of(new PivotProvider.Field("REGION", "string", "", ""), new PivotProvider.Field("PNL", "number", "", ""));
        List<Object[]> rows = List.of(new Object[] {"AMER", 1.0}, new Object[] {"AMER", 0.25}, new Object[] {"APAC", 0.0},
                new Object[] {"EMEA", 10.0}, new Object[] {"EMEA", 4.5});
        PivotCore core = new PivotCore(List.of(new RowsProvider("trades", "Trades", fields, rows)), StateCache.none(), PivotCore.Settings.defaults());
        return core.query(Viewer.of("rita"), PivotView.parse(Map.of("source", "trades", "rows", List.of("REGION"),
                "values", List.of(Map.of("measure", "sum(PNL)", "as", "P")), "top", Map.of("REGION", Map.of("n", 1, "by", "P")))));
    }

    @Test
    void theOthersMemberIsWrittenInWordsInCellsAndMembers() {
        Descriptor d = new AnalyticsEngine().descriptor();
        Map<String, Object> answer = top1();
        Table cells = AnswerTables.cells(d.schema("cells"), answer);
        Table members = AnswerTables.members(d.schema("members"), answer);
        assertThat(List.of(cells.texts("ROW"))).contains("REGION=(others)", "REGION=EMEA", "*");
        assertThat(List.of(members.texts("PATH"))).contains("REGION=(others)");
        assertThat(members.flags("OTHERS")).containsExactly(false, false, true, false);
        for (String c : List.of("ROW", "COLUMN")) {
            for (String text : cells.texts(c)) {
                assertThat(text).as(c).doesNotContain("\u0000");
            }
        }
        for (String c : List.of("PATH", "MEMBER", "PARENT")) {
            for (String text : members.texts(c)) {
                assertThat(text == null ? "" : text).as(c).doesNotContain("\u0000");
            }
        }
    }

    @Test
    void theOthersMemberIsReadBackFromACell() {
        SortedMap<String, String> coords = AnswerTables.read("REGION=(others)");
        assertThat(coords).containsOnlyKeys("REGION").containsEntry("REGION", CellKey.OTHERS);
        assertThat(AnswerTables.shown(CellKey.of(coords).canonical())).isEqualTo("REGION=(others)");
        assertThat(AnswerTables.shown(null)).isNull();
    }
}
