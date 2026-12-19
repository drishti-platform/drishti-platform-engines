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

import com.ash.drishtiplatform.api.engine.Step;
import com.ash.drishtiplatform.api.engine.Steps;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The steps that explain a figure, built from values alone. A plain sum, count, average, minimum or maximum is one step a reader recomputes
 * from the cell's member values (Rachana-EL over them); every other figure is one opaque step that names the workbook cell holding it.
 */
final class CellSteps {

    /** Why a figure is opaque. */
    static final String OPAQUE_WHY = "made by the pivot engine's own aggregation function (a formula, show-as, a holistic or once-per-parent measure, "
            + "money conversion, or more member rows than workbook-rows); its value is in the workbook";

    private CellSteps() {}

    /** The figure as a function of the cell's member values: {@code sum(x)}, {@code avg(x)}, {@code min(x)}, {@code max(x)}, {@code count(x)}, or the member count. */
    static Step figure(String label, Plain.Fn fn, List<Double> members, Object value) {
        String text = "The figure of " + label;
        if (fn.field() == null) {
            return Steps.of("figure", text, "step.members", Map.of(), value);
        }
        return Steps.of("figure", text, fn.function() + "(x)", Map.of("x", List.copyOf(members)), value);
    }

    /** A figure the pivot engine made itself: its value, why it is not recomputed, and the workbook cell that holds it. */
    static Step opaque(String label, String dataCell, Object value) {
        return Steps.opaque("figure", "The figure of " + label, OPAQUE_WHY, dataCell, value);
    }

    /**
     * The steps of a figure of the {@code changes} output: the two sides are opaque (the answers of two dates, in the workbook) and the change
     * is the difference, a side that has no figure reading as 0. The last step is the asked column's.
     */
    static List<Step> change(String column, int row, Double before, Double after, Double change) {
        List<Step> steps = new ArrayList<>();
        if ("BEFORE".equals(column) || "CHANGE".equals(column)) {
            if (before != null) {
                steps.add(Steps.opaque("before", "The figure at the other date", OPAQUE_WHY, AnalyticsBook.changesCell(row, "BEFORE"), before));
            }
        }
        if ("AFTER".equals(column) || "CHANGE".equals(column)) {
            if (after != null) {
                steps.add(Steps.opaque("after", "The figure here", OPAQUE_WHY, AnalyticsBook.changesCell(row, "AFTER"), after));
            }
        }
        if ("CHANGE".equals(column)) {
            steps.add(Steps.of("change", "The change", "after - before", Map.of("after", after == null ? 0.0 : after, "before", before == null ? 0.0 : before), change));
        }
        return steps;
    }
}
