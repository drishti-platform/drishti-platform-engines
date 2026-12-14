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

import com.ash.drishtiplatform.engines.analytics.rachana.EngineFunctions;
import com.ash.drishtiplatform.engines.analytics.rachana.MathFunctions;
import com.ash.drishtiplatform.math.core.Vec;
import com.ash.drishtiplatform.math.stats.test.Alternative;
import com.ash.drishtiplatform.math.stats.test.HypothesisTests;
import com.ash.drishtiplatform.rachana.Rachana;
import com.ash.drishtiplatform.rachana.RachanaOptions;
import com.ash.drishtiplatform.rachana.api.Node;
import com.ash.drishtiplatform.rachana.el.EvalContext;
import com.ash.drishtiplatform.rachana.el.Values;
import com.ash.drishtiplatform.rachana.format.Formats;
import com.ash.drishtiplatform.rachana.profile.Profile;
import org.junit.jupiter.api.Test;

/** The provider beside the pivot engine's in one Rachana instance: no clash, and expressions over lists evaluate. */
class MathFunctionsInRachanaTest {
    private static Object eval(String expr) {
        Profile drishti = Profile.named("drishti").functions(new EngineFunctions(), new MathFunctions()).build();
        Rachana r = Rachana.with(RachanaOptions.defaults(), drishti);
        return r.compiler().compile(expr).eval(EvalContext.of(Node.nullValue(), Formats.defaults()));
    }

    @Test
    void aTTestOverListLiteralsGivesThePairedPValue() {
        double expected = HypothesisTests.pairedTTest(Vec.of(3.1, 2.4, 5.6, 4.8, 3.9, 4.4, 2.9, 5.1), Vec.of(2.8, 3.3, 4.1, 3.6, 2.2, 3.9, 3.0, 2.7),
                Alternative.TWO_SIDED).pValue();
        Object got = eval("t_test([3.1, 2.4, 5.6, 4.8, 3.9, 4.4, 2.9, 5.1], [2.8, 3.3, 4.1, 3.6, 2.2, 3.9, 3.0, 2.7], 2, 1)");
        assertThat(Values.number(got)).isEqualTo(expected);
    }

    @Test
    void madAndEwmaEvaluate() {
        assertThat(Values.number(eval("mad([1, 2, 3, 4, 100])"))).isEqualTo(1.0);
        Object e = eval("ewma([1, 2, 3, 4], 0.5)");
        assertThat(e).isInstanceOf(Node.class);
        assertThat(((Node) e).size()).isEqualTo(4);
    }

    @Test
    void theTwoPromotedReservedNamesAreAllowedFromTheProfile() {
        assertThat(eval("winsorize([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 0.1)")).isInstanceOf(Node.class);
        assertThat(eval("ewma([1, 2], 0.5)")).isInstanceOf(Node.class);
    }
}
