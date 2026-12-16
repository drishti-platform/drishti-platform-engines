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

import com.ash.drishtiplatform.api.engine.Step;
import com.ash.drishtiplatform.api.engine.tck.RachanaEl;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The steps of a figure recompute under Rachana's own evaluator, from the step's given values and the steps before it. */
@Tag("kernel")
class CellStepsTest {

    private static final RachanaEl EL = new RachanaEl();

    private static List<Double> values() {
        Random r = new Random(5);
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            out.add(Math.round((r.nextGaussian() * 5e4) * 100) / 100.0);
        }
        return out;
    }

    private static Object eval(Step s, Map<String, Object> earlier) {
        Map<String, Object> doc = new LinkedHashMap<>(s.given());
        doc.put("step", earlier);
        return EL.eval(s.formula(), doc);
    }

    private static void closeTo(Object got, double want) {
        assertThat(((Number) got).doubleValue()).isBetween(want - 1e-12 * Math.max(1, Math.abs(want)), want + 1e-12 * Math.max(1, Math.abs(want)));
    }

    @Test
    void everyPlainFunctionIsOneStepThatRecomputesFromTheMemberValues() {
        List<Double> v = values();
        double sum = v.stream().mapToDouble(d -> d).sum();
        Map<String, Double> want = Map.of("sum", sum, "avg", sum / v.size(), "min", v.stream().mapToDouble(d -> d).min().orElseThrow(),
                "max", v.stream().mapToDouble(d -> d).max().orElseThrow(), "count", (double) v.size());
        for (Map.Entry<String, Double> e : want.entrySet()) {
            Step s = CellSteps.figure("F", new Plain.Fn(e.getKey(), "PNL"), v, e.getValue());
            assertThat(s.opaque()).isFalse();
            closeTo(eval(s, Map.of()), e.getValue());
        }
    }

    @Test
    void countOfTheRowsIsTheMemberCountOfTheStepBefore() {
        Step s = CellSteps.figure("N", new Plain.Fn("count", null), List.of(), 50L);
        assertThat(s.formula()).isEqualTo("step.members");
        assertThat(((Number) eval(s, Map.of("members", 50L))).longValue()).isEqualTo(50L);
    }

    @Test
    void anOpaqueStepSaysWhyAndNamesItsWorkbookCell() {
        Step s = CellSteps.opaque("F", AnalyticsBook.dataCell(3), 12.5);
        assertThat(s.opaque()).isTrue();
        assertThat(s.why()).isNotBlank();
        assertThat(s.cell()).isEqualTo("Data!$D$5");
        assertThat(s.value()).isEqualTo(12.5);
    }

    @Test
    void theStepsOfAChangeEndAtTheAskedColumnAndTheDifferenceEvaluates() {
        List<Step> steps = CellSteps.change("CHANGE", 4, 2.0, 3.5, 1.5);
        assertThat(steps).extracting(Step::name).containsExactly("before", "after", "change");
        assertThat(steps.get(0).cell()).isEqualTo("Data!$M$6");
        assertThat(steps.get(1).cell()).isEqualTo("Data!$N$6");
        closeTo(eval(steps.get(2), Map.of("before", 2.0, "after", 3.5)), 1.5);
        List<Step> oneSide = CellSteps.change("CHANGE", 0, null, 5.0, 5.0);
        assertThat(oneSide).extracting(Step::name).containsExactly("after", "change");
        closeTo(eval(oneSide.get(1), Map.of("after", 5.0)), 5.0);
        assertThat(CellSteps.change("BEFORE", 0, 2.0, 3.5, 1.5)).extracting(Step::name).containsExactly("before");
        assertThat(CellSteps.change("AFTER", 0, 2.0, 3.5, 1.5)).extracting(Step::name).containsExactly("after");
    }
}
