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
package com.ash.drishtiplatform.engines.analytics.rachana;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ash.drishtiplatform.api.DataNode;
import com.ash.drishtiplatform.rachana.RachanaCode;
import com.ash.drishtiplatform.rachana.el.ElException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The Sutra list form of the once aggregates: one value per parent as before, and an error with the words of the pivot's note when a parent has two. */
@Tag("kernel")
class OnceAggregatesTest {

    private static DataNode legs(int quantityOfSecondLeg) {
        return DataNode.of(List.of(Map.of("QUANTITY", 1, "TRADE_ID", "T1"), Map.of("QUANTITY", quantityOfSecondLeg, "TRADE_ID", "T1"),
                Map.of("QUANTITY", 5, "TRADE_ID", "T2")));
    }

    @Test
    void oneValuePerParentIsCountedOnce() {
        assertThat(String.valueOf(OnceAggregates.apply("sum_once", List.of(legs(1), "QUANTITY", "TRADE_ID")))).isEqualTo("6");
        assertThat(String.valueOf(OnceAggregates.apply("count_once", List.of(legs(1), "QUANTITY", "TRADE_ID")))).isEqualTo("2");
    }

    @Test
    void aParentWithTwoValuesIsAnErrorWithTheWordsOfThePivotsNote() {
        assertThatThrownBy(() -> OnceAggregates.apply("sum_once", List.of(legs(3), "QUANTITY", "TRADE_ID"))).isInstanceOf(ElException.class)
                .hasMessageContaining("sum_once needs one value per parent: 2 parents carry 3 values")
                .satisfies(e -> assertThat(((ElException) e).code()).isEqualTo(RachanaCode.EL_EVAL));
        assertThat(String.valueOf(OnceAggregates.apply("count_once", List.of(legs(3), "QUANTITY", "TRADE_ID")))).as("count_once never conflicts").isEqualTo("2");
    }
}
