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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The fields of the table that a view reads, in every place a view names one. */
@Tag("kernel")
class ViewFieldsTest {

    private static PivotView view(Map<String, Object> extra) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>(Map.of("source", "trades", "values", List.of("count()")));
        m.putAll(extra);
        return PivotView.parse(m);
    }

    @Test
    void dimensionsWithAGrainAreTheirField() {
        assertThat(ViewFields.of(view(Map.of("rows", List.of("REGION", "TRADE_DATE:month"), "columns", List.of("DESK"))))).containsExactly("DESK", "REGION", "TRADE_DATE");
    }

    @Test
    void filtersTheCurrencyAndOpenNodesNameFields() {
        PivotView v = view(Map.of("rows", List.of("REGION"), "filters", Map.of("CCY", List.of("USD")),
                "currency", Map.of("report", "USD", "field", "BOOK_CCY", "rates", Map.of("EUR", 1.1)),
                "expanded", List.of(Map.of("axis", "rows", "path", List.of(List.of("REGION", "EMEA")), "by", "DESK"))));
        assertThat(ViewFields.of(v)).containsExactly("BOOK_CCY", "CCY", "DESK", "REGION");
    }

    @Test
    void measuresNameTheFieldsTheyReadIncludingTheirConditions() {
        PivotView v = view(Map.of("values", List.of("sum(PNL) / sum(NOTIONAL)", "calc(sum(PNL), where = DESK == 'FX' && TRADE_DATE != null)", "count()")));
        assertThat(ViewFields.of(v)).containsExactly("DESK", "NOTIONAL", "PNL", "TRADE_DATE");
    }

    @Test
    void aMeasureThatDoesNotReadAndACustomFunctionNameNothing() {
        PivotView v = view(Map.of("rows", List.of("REGION"), "values", List.of("frobnicate(PNL)", "fn:mine(PNL)")));
        assertThat(ViewFields.of(v)).containsExactly("REGION");
    }

    @Test
    void aSortOrTopByNamesAValueNotAField() {
        PivotView v = view(Map.of("rows", List.of("REGION"), "values", List.of(Map.of("measure", "sum(PNL)", "as", "P")), "sort", Map.of("REGION", Map.of("by", "P", "desc", true)),
                "top", Map.of("REGION", Map.of("n", 2, "by", "P"))));
        assertThat(ViewFields.of(v)).containsExactly("PNL", "REGION");
    }
}
