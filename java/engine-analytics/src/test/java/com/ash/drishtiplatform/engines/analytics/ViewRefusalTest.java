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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ash.drishtiplatform.api.analytics.preview.PivotProvider;
import com.ash.drishtiplatform.api.error.ErrorCode;
import com.ash.drishtiplatform.engines.analytics.formula.FormulaFunction;
import com.ash.drishtiplatform.engines.analytics.formula.FormulaLowering;
import com.ash.drishtiplatform.engines.analytics.functions.Functions;
import com.ash.drishtiplatform.engines.analytics.functions.ViewRefusal;
import com.ash.drishtiplatform.engines.analytics.rows.RowsProvider;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A refusal says what it is by its type: the code of a refused view never depends on its words. */
@Tag("kernel")
class ViewRefusalTest {

    private static RowsProvider rows() {
        return new RowsProvider("t", "T", List.of(new PivotProvider.Field("PNL", "number", "", ""), new PivotProvider.Field("DESK", "string", "", "")),
                List.<Object[]>of(new Object[] {1.0, "FX"}));
    }

    private static FormulaLowering.FormulaException refused(String formula) {
        try {
            FormulaFunction.of(formula);
        } catch (FormulaLowering.FormulaException e) {
            return e;
        }
        throw new AssertionError(formula + " was not refused");
    }

    @Test
    void aFormulaRefusalSaysWhyByType() {
        assertThat(refused("frobnicate(PNL) / count()").why()).isEqualTo(ViewRefusal.Why.UNKNOWN_FUNCTION);
        assertThat(refused("sum(sum(PNL))").why()).isEqualTo(ViewRefusal.Why.AGGREGATE_MISUSE);
        assertThat(refused("PNL").why()).isEqualTo(ViewRefusal.Why.AGGREGATE_MISUSE);
        assertThat(refused("PNL * 2").why()).isEqualTo(ViewRefusal.Why.AGGREGATE_MISUSE);
        assertThat(refused("sum(PNL) +").why()).as("a formula that does not read says nothing of kind").isNull();
    }

    @Test
    void aMeasureOfAnUnknownFunctionIsAViewRefusalWithTheOldWords() {
        assertThatThrownBy(() -> Functions.parse("frobnicate(PNL)", null, rows())).isInstanceOfSatisfying(ViewRefusal.class, e -> {
            assertThat(e.why()).isEqualTo(ViewRefusal.Why.UNKNOWN_FUNCTION);
            assertThat(e.errorCode()).isEqualTo(ErrorCode.PIVOT_BAD_VIEW);
            assertThat(e.getMessage()).startsWith("DRS-5701").contains("frobnicate(PNL): no function 'frobnicate'; the built-ins: ");
        });
    }

    @Test
    void aCompositeMeasureIsRefusedByItsKindWithTheWordsOfTheView() {
        assertThatThrownBy(() -> Functions.parse("sum(sum(PNL))", null, rows())).isInstanceOfSatisfying(ViewRefusal.class,
                e -> assertThat(e.why()).isEqualTo(ViewRefusal.Why.AGGREGATE_MISUSE));
        assertThatThrownBy(() -> Functions.parse("frobnicate(PNL) / count()", null, rows())).isInstanceOfSatisfying(ViewRefusal.class,
                e -> assertThat(e.why()).isEqualTo(ViewRefusal.Why.UNKNOWN_FUNCTION));
    }

    @Test
    void aFunctionOfModelQueriesIsNotAPivotValue() {
        assertThatThrownBy(() -> Functions.parse("share_of(sum(PNL), over=[DESK])", null, rows())).isInstanceOfSatisfying(ViewRefusal.class, e -> {
            assertThat(e.why()).isEqualTo(ViewRefusal.Why.UNKNOWN_FUNCTION);
            assertThat(e.getMessage()).contains("share_of is a function of model queries").contains("pct_of_total(...)");
        });
        assertThat(Functions.parse("calc(sum(PNL), where = DESK == 'FX')", null, rows()).id()).as("calc with where is a pivot formula").contains("calc");
    }
}
