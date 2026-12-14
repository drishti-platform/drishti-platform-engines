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

import com.ash.drishtiplatform.engines.analytics.rachana.MathFunctions;
import com.ash.drishtiplatform.math.core.Vec;
import com.ash.drishtiplatform.math.stats.descriptive.Ranks;
import com.ash.drishtiplatform.math.stats.distribution.Distributions;
import com.ash.drishtiplatform.math.stats.robust.Robust;
import com.ash.drishtiplatform.math.stats.series.Series;
import com.ash.drishtiplatform.math.stats.test.Alternative;
import com.ash.drishtiplatform.math.stats.test.HypothesisTests;
import com.ash.drishtiplatform.rachana.api.Node;
import com.ash.drishtiplatform.rachana.el.ElException;
import com.ash.drishtiplatform.rachana.el.FunctionProvider;
import com.ash.drishtiplatform.rachana.el.Values;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Each of the eighteen functions gives, bit for bit, what the direct Drishti Math call gives; and the rules of nulls, masks, pairs and words. */
class MathFunctionsTest {
    private static final double[] X = {3.1, 2.4, 5.6, 4.8, 3.9, 4.4, 2.9, 5.1};
    private static final double[] Y = {2.8, 3.3, 4.1, 3.6, 2.2, 3.9, 3.0, 2.7};

    private static Object call(String name, Object... args) {
        FunctionProvider.Provided p = new MathFunctions().functions().stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
        return p.function().apply(java.util.Arrays.asList(args), null);
    }

    private static Node list(double... v) {
        List<Node> n = new ArrayList<>();
        for (double d : v) {
            n.add(Node.of(d));
        }
        return Node.list(n);
    }

    private static Node listOf(Object... v) {
        List<Node> n = new ArrayList<>();
        for (Object o : v) {
            n.add(o == null ? Node.nullValue() : o instanceof Node x ? x : Node.of(((Number) o).doubleValue()));
        }
        return Node.list(n);
    }

    private static double num(Object o) {
        return Values.number(o);
    }

    private static void same(Object got, double expected) {
        assertThat(Double.doubleToLongBits(num(got))).isEqualTo(Double.doubleToLongBits(((Number) Values.normalise(expected)).doubleValue()));
    }

    @Test
    void theTestsEqualTheDirectCalls() {
        Vec x = Vec.of(X);
        Vec y = Vec.of(Y);
        same(call("t_test", list(X), list(Y), 2.0, 1.0), HypothesisTests.pairedTTest(x, y, Alternative.TWO_SIDED).pValue());
        same(call("t_test", list(X), list(Y), 2.0, 2.0), HypothesisTests.pooledTTest(x, y, Alternative.TWO_SIDED).pValue());
        same(call("t_test", list(X), list(Y), 2.0, 3.0), HypothesisTests.welchTTest(x, y, Alternative.TWO_SIDED).pValue());
        same(call("t_test", list(X), list(Y)), HypothesisTests.pooledTTest(x, y, Alternative.TWO_SIDED).pValue());
        same(call("f_test", list(X), list(Y)), HypothesisTests.fTest(x, y, Alternative.TWO_SIDED).pValue());
        same(call("z_test", list(X), 3.5), HypothesisTests.zTest(x, 3.5, Double.NaN, Alternative.GREATER).pValue());
        same(call("z_test", list(X), 3.5, 1.0), HypothesisTests.zTest(x, 3.5, 1.0, Alternative.GREATER).pValue());
        same(call("chisq_test", list(18, 22, 27, 33), list(25, 25, 25, 25)),
                HypothesisTests.chiSquaredGoodnessOfFit(Vec.of(18, 22, 27, 33), Vec.of(25, 25, 25, 25), 0).pValue());
        same(call("ks_test", list(X), list(Y)), HypothesisTests.kolmogorovSmirnovTwoSample(x, y).pValue());
        same(call("jarque_bera_test", list(X)), HypothesisTests.jarqueBera(x).pValue());
    }

    @Test
    void oneTailIsHalfTheTwoSidedPValueExactly() {
        double two = num(call("t_test", list(X), list(Y), 2.0, 1.0));
        assertThat(num(call("t_test", list(X), list(Y), 1.0, 1.0))).isEqualTo(two / 2);
    }

    @Test
    void theRobustSeriesAndDistributionFunctionsEqualTheDirectCalls() {
        Vec x = Vec.of(X);
        Vec y = Vec.of(Y);
        same(call("mad", list(X)), Robust.mad(x, false));
        same(call("mad", list(X), true), Robust.mad(x, true));
        same(call("huber_location", list(X)), Robust.huberLocation(x, 1.345));
        same(call("huber_location", list(X), 2.0), Robust.huberLocation(x, 2.0));
        same(call("theil_sen_slope", list(X), list(Y)), Robust.theilSen(y, x).slope());
        same(call("theil_sen_intercept", list(X), list(Y)), Robust.theilSen(y, x).intercept());
        same(call("spearman", list(X), list(Y)), Ranks.spearman(x, y));
        same(call("autocorr", list(X), 1.0), Series.autocorrelation(x, 1)[1]);
        double[] w = Robust.winsorise(x, 0.1);
        Node got = (Node) call("winsorize", list(X), 0.1);
        for (int i = 0; i < w.length; i++) {
            same(got.get(i), w[i]);
        }
        double[] e = Series.ewma(x, 0.3);
        Node eg = (Node) call("ewma", list(X), 0.3);
        assertThat(eg.size()).isEqualTo(e.length);
        for (int i = 0; i < e.length; i++) {
            same(eg.get(i), e[i]);
        }
        same(call("gev_dist", 1.0, 0.0, 1.0, 0.2, true), Distributions.gev(0, 1, 0.2).cdf(1));
        same(call("gev_dist", 1.0, 0.0, 1.0, 0.2, false), Distributions.gev(0, 1, 0.2).pdf(1));
        same(call("gev_inv", 0.9, 0.0, 1.0, 0.2), Distributions.gev(0, 1, 0.2).quantile(0.9));
        same(call("gpd_dist", 1.0, 0.0, 1.0, 0.2, true), Distributions.gpd(0, 1, 0.2).cdf(1));
        same(call("gpd_dist", 1.0, 0.0, 1.0, 0.2, false), Distributions.gpd(0, 1, 0.2).pdf(1));
        same(call("gpd_inv", 0.9, 0.0, 1.0, 0.2), Distributions.gpd(0, 1, 0.2).quantile(0.9));
    }

    @Test
    void nullsAreSkippedInASingleListAndPairsDropWhereOneIsMissing() {
        same(call("mad", listOf(3.1, null, 2.4, 5.6, null)), Robust.mad(Vec.of(3.1, 2.4, 5.6), false));
        same(call("spearman", listOf(1, 2, null, 4, 5, 7), listOf(2, 1, 3, null, 6, 9)), Ranks.spearman(Vec.of(1, 2, 5, 7), Vec.of(2, 1, 6, 9)));
        assertThat(call("mad", listOf(null, null))).isNull();
        assertThat(call("mad", (Object) null)).isNull();
    }

    @Test
    void pairedListsOfDifferentLengthsAreRefusedAndUnpairedOnesSkipTheirNullsEach() {
        assertThatThrownBy(() -> call("spearman", list(1, 2, 3), list(1, 2))).isInstanceOf(ElException.class).hasMessageContaining("spearman").hasMessageContaining("differ in length");
        same(call("f_test", listOf(3.1, null, 2.4, 5.6), listOf(2.8, 3.3, null, 4.1, 3.6)),
                HypothesisTests.fTest(Vec.of(3.1, 2.4, 5.6), Vec.of(2.8, 3.3, 4.1, 3.6), Alternative.TWO_SIDED).pValue());
    }

    @Test
    void aMaskedElementMakesTheResultMasked() {
        Object r = call("mad", listOf(3.1, Node.masked(), 2.4));
        assertThat(Values.masked(r)).isTrue();
        assertThat(Values.masked(call("t_test", listOf(1, 2, 3), listOf(1, Node.masked(), 3)))).isTrue();
    }

    @Test
    void aTextElementIsAnErrorNamingTheFunctionAndTheArgument() {
        assertThatThrownBy(() -> call("mad", listOf(1, Node.of("abc"), 3))).isInstanceOf(ElException.class).hasMessageContaining("mad")
                .hasMessageContaining("element 2 of argument 1");
    }

    @Test
    void badOptionsAreErrorsInWords() {
        assertThatThrownBy(() -> call("t_test", list(X), list(Y), 3.0)).isInstanceOf(ElException.class).hasMessageContaining("t_test");
        assertThatThrownBy(() -> call("t_test", list(X), list(Y), 2.0, 4.0)).isInstanceOf(ElException.class);
        assertThatThrownBy(() -> call("autocorr", list(X), 0.0)).isInstanceOf(ElException.class);
        assertThatThrownBy(() -> call("autocorr", list(X), 8.0)).isInstanceOf(ElException.class);
        assertThatThrownBy(() -> call("winsorize", list(X), 0.9)).isInstanceOf(ElException.class);
        assertThatThrownBy(() -> call("ewma", listOf(1, null, 3), 0.3)).isInstanceOf(ElException.class).hasMessageContaining("a value at every position");
    }

    @Test
    void winsorizeKeepsEmptyPlacesEmpty() {
        Node r = (Node) call("winsorize", listOf(1, null, 3, 100, 2, 4, 5, 6, 7, 8), 0.1);
        assertThat(r.size()).isEqualTo(10);
        assertThat(Values.simplify(r.get(1))).isNull();
    }
}
