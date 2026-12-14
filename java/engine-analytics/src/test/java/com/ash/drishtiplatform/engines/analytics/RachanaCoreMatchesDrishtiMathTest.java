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

import com.ash.drishtiplatform.math.stats.distribution.Distribution;
import com.ash.drishtiplatform.math.stats.distribution.Distributions;
import com.ash.drishtiplatform.rachana.Rachana;
import com.ash.drishtiplatform.rachana.api.Node;
import com.ash.drishtiplatform.rachana.el.EvalContext;
import com.ash.drishtiplatform.rachana.el.Values;
import com.ash.drishtiplatform.rachana.format.Formats;
import java.util.function.DoubleUnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * The named exception to "one way" (one-way audit, FUNCTION_CATALOGUE 9b): Rachana Core keeps its own distributions because Core is cross-compiled to
 * the browser and cannot take Drishti Math. This is the guard that the two never drift: on every function they share, Core's value equals Drishti Math's
 * to a relative 1e-10 over a grid of arguments (the cumulative form, the density form, and the inverse).
 */
class RachanaCoreMatchesDrishtiMathTest {
    private static final Rachana CORE = Rachana.core();

    private static double core(String expr) {
        return Values.number(CORE.compiler().compile(expr).eval(EvalContext.of(Node.nullValue(), Formats.defaults())));
    }

    private static void agree(String what, double coreValue, double mathValue) {
        double scale = Math.max(Math.abs(mathValue), 1e-300);
        assertThat(Math.abs(coreValue - mathValue) / scale).as(what + ": core " + coreValue + ", math " + mathValue).isLessThanOrEqualTo(1e-10);
    }

    private static void sweep(String name, String argsTail, Distribution d, double[] xs, double[] ps) {
        for (double x : xs) {
            agree(name + " cdf " + x, core(name.replace("#", "dist") + "(" + x + argsTail + ", true)"), d.cdf(x));
            agree(name + " pdf " + x, core(name.replace("#", "dist") + "(" + x + argsTail + ", false)"), d.pdf(x));
        }
        for (double p : ps) {
            agree(name + " inv " + p, core(name.replace("#", "inv") + "(" + p + argsTail + ")"), d.quantile(p));
        }
    }

    private static final double[] PS = {0.001, 0.05, 0.25, 0.5, 0.9, 0.975, 0.999};

    @Test
    void theNormalAgrees() {
        sweep("norm_#", ", 1.5, 2.0", Distributions.normal(1.5, 2.0), new double[] {-4, -0.5, 0.0, 1.5, 3.2, 7.0}, PS);
    }

    @Test
    void studentTChiSquaredAndFAgree() {
        sweep("t_#", ", 7", Distributions.studentT(7), new double[] {-3.0, -0.4, 0.0, 1.1, 2.6}, PS);
        sweep("chisq_#", ", 5", Distributions.chiSquared(5), new double[] {0.3, 1.0, 4.0, 9.5, 20.0}, PS);
        sweep("f_#", ", 6, 4", Distributions.fDist(6, 4), new double[] {0.2, 0.9, 2.0, 6.0}, PS);
    }

    @Test
    void gammaBetaAndLogNormalAgree() {
        sweep("gamma_#", ", 3.0, 2.0", Distributions.gamma(3.0, 2.0), new double[] {0.5, 2.0, 6.0, 15.0}, PS);
        sweep("lognorm_#", ", 0.3, 0.8", Distributions.lognormal(0.3, 0.8), new double[] {0.2, 1.0, 2.5, 8.0}, PS);
        for (double x : new double[] {0.1, 0.4, 0.8}) {
            Distribution b = Distributions.beta(8, 10);
            agree("beta cdf " + x, core("beta_dist(" + x + ", 8, 10, true)"), b.cdf(x));
        }
    }
}
