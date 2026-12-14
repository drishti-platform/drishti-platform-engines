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

import com.ash.drishtiplatform.math.core.MathException;
import com.ash.drishtiplatform.math.core.Vec;
import com.ash.drishtiplatform.math.stats.descriptive.Ranks;
import com.ash.drishtiplatform.math.stats.distribution.Distribution;
import com.ash.drishtiplatform.math.stats.distribution.Distributions;
import com.ash.drishtiplatform.math.stats.robust.Robust;
import com.ash.drishtiplatform.math.stats.series.Series;
import com.ash.drishtiplatform.math.stats.test.Alternative;
import com.ash.drishtiplatform.math.stats.test.HypothesisTests;
import com.ash.drishtiplatform.rachana.api.Node;
import com.ash.drishtiplatform.rachana.el.FunctionProvider;
import com.ash.drishtiplatform.rachana.el.Values;
import java.util.ArrayList;
import java.util.List;

/**
 * Drishti Math's tests, robust statistics, series and extreme-value distributions for Rachana (EL expressions and Sutra), found by
 * {@link java.util.ServiceLoader} beside {@link EngineFunctions}. Each function is exactly one Drishti Math call on the list's numbers
 * ({@link MathArgs} is the only place elements become doubles). A masked element makes the result masked; an empty list gives empty; a NaN or
 * infinite result gives empty; a refusal of Drishti Math is the function's error in Drishti Math's words. Drishti Math is the framework's (provided,
 * one copy); this class holds no state.
 */
public final class MathFunctions implements FunctionProvider {

    /** Who provides, as the catalogue and a refusal name it. */
    public static final String SOURCE = "Drishti Math (engine-analytics)";

    @Override
    public String source() {
        return SOURCE;
    }

    @Override
    public List<Provided> functions() {
        List<Provided> out = new ArrayList<>();
        add(out, "t_test", 2, 4, "xs, ys, [tails=2], [type=2]", "holistic",
                "the p-value of a t test of two lists (Excel's T.TEST): type 1 paired, 2 equal variances, 3 unequal variances; tails 1 or 2",
                "t_test($.TRADES[*].PNL, $.TRADES[*].PNL_PRIOR, 2, 1)", MathFunctions::tTest);
        add(out, "f_test", 2, 2, "xs, ys", "holistic", "the two-sided p-value of an F test of equal variances (Excel's F.TEST)",
                "f_test($.TRADES[*].PNL, $.TRADES[*].PNL_PRIOR)", a -> two("f_test", a, (x, y) -> HypothesisTests.fTest(x, y, Alternative.TWO_SIDED).pValue()));
        add(out, "z_test", 2, 3, "xs, mu0, [sigma]", "holistic", "the one-sided p-value of a z test of the mean against mu0 (Excel's Z.TEST); sigma defaults to the sample's",
                "z_test($.TRADES[*].PNL, 0)", MathFunctions::zTest);
        add(out, "chisq_test", 2, 2, "observed, expected", "holistic", "the p-value of a chi-squared goodness-of-fit test, k - 1 degrees of freedom (Excel's CHISQ.TEST on one row)",
                "chisq_test($.BUCKETS[*].OBSERVED, $.BUCKETS[*].EXPECTED)", a -> pair("chisq_test", a, (o, e) -> HypothesisTests.chiSquaredGoodnessOfFit(o, e, 0).pValue()));
        add(out, "ks_test", 2, 2, "xs, ys", "holistic", "the p-value of the two-sample Kolmogorov-Smirnov test",
                "ks_test($.TRADES[*].PNL, $.TRADES[*].PNL_PRIOR)", a -> two("ks_test", a, (x, y) -> HypothesisTests.kolmogorovSmirnovTwoSample(x, y).pValue()));
        add(out, "jarque_bera_test", 1, 1, "xs", "holistic", "the p-value of the Jarque-Bera test of normality",
                "jarque_bera_test($.TRADES[*].PNL)", a -> one("jarque_bera_test", a, x -> HypothesisTests.jarqueBera(x).pValue()));
        add(out, "mad", 1, 2, "xs, [scaled=false]", "holistic", "the median absolute deviation; scaled, it estimates the standard deviation of a normal sample",
                "mad($.TRADES[*].PNL)", a -> one("mad", a, x -> Robust.mad(x, a.size() > 1 && Values.truthy(a.get(1)))));
        add(out, "huber_location", 1, 2, "xs, [k=1.345]", "holistic", "Huber's robust location of the list, with tuning constant k",
                "huber_location($.TRADES[*].PNL)", a -> one("huber_location", a, x -> Robust.huberLocation(x, a.size() > 1 ? number("huber_location", 2, a.get(1)) : 1.345)));
        add(out, "winsorize", 2, 2, "xs, p", "list", "the list with the lowest and highest proportion p of its numbers pulled in to the nearest kept value; empty places stay empty",
                "winsorize($.TRADES[*].PNL, 0.05)", MathFunctions::winsorize);
        add(out, "theil_sen_slope", 2, 2, "ys, xs", "holistic", "the Theil-Sen (median of pairwise slopes) slope of y on x, y first as slope",
                "theil_sen_slope($.TRADES[*].PNL, $.TRADES[*].QUANTITY)", a -> pair("theil_sen_slope", a, (y, x) -> Robust.theilSen(x, y).slope()));
        add(out, "theil_sen_intercept", 2, 2, "ys, xs", "holistic", "the Theil-Sen intercept of y on x, y first as intercept",
                "theil_sen_intercept($.TRADES[*].PNL, $.TRADES[*].QUANTITY)", a -> pair("theil_sen_intercept", a, (y, x) -> Robust.theilSen(x, y).intercept()));
        add(out, "spearman", 2, 2, "xs, ys", "holistic", "Spearman's rank correlation of two paired lists",
                "spearman($.TRADES[*].PNL, $.TRADES[*].QUANTITY)", a -> pair("spearman", a, Ranks::spearman));
        add(out, "ewma", 2, 2, "xs, alpha", "list", "the exponentially weighted moving average with weight alpha on the newest value",
                "ewma($.TRADES[*].PNL, 0.3)", MathFunctions::ewma);
        add(out, "autocorr", 2, 2, "xs, lag", "holistic", "the sample autocorrelation at the lag (a whole number from 1 to n - 1)",
                "autocorr($.TRADES[*].PNL, 1)", MathFunctions::autocorr);
        add(out, "gev_dist", 5, 5, "x, mu, sigma, xi, cumulative", "scalar", "the generalised extreme value distribution at x: the cumulative probability or the density",
                "gev_dist(1, 0, 1, 0.2, true)", a -> dist("gev_dist", a, true));
        add(out, "gev_inv", 4, 4, "p, mu, sigma, xi", "scalar", "the generalised extreme value quantile of probability p",
                "gev_inv(0.9, 0, 1, 0.2)", a -> inv("gev_inv", a, true));
        add(out, "gpd_dist", 5, 5, "x, mu, sigma, xi, cumulative", "scalar", "the generalised Pareto distribution at x: the cumulative probability or the density",
                "gpd_dist(1, 0, 1, 0.2, true)", a -> dist("gpd_dist", a, false));
        add(out, "gpd_inv", 4, 4, "p, mu, sigma, xi", "scalar", "the generalised Pareto quantile of probability p",
                "gpd_inv(0.9, 0, 1, 0.2)", a -> inv("gpd_inv", a, false));
        return out;
    }

    /** The names this provider gives, for the engine's measure-level stubs never to shadow. */
    static List<String> names() {
        return new MathFunctions().functions().stream().map(Provided::name).toList();
    }

    private interface Body {
        Object run(List<Object> a);
    }

    private interface OneList {
        double of(Vec x);
    }

    private interface TwoLists {
        double of(Vec x, Vec y);
    }

    private static void add(List<Provided> out, String name, int min, int max, String args, String form, String description, String example, Body body) {
        out.add(new Provided(name, min, max, args, form, description, example, (a, c) -> guard(name, a, body)));
    }

    /** Runs a body, turns Drishti Math's refusals into the function's error and a masked or non-finite result into mask or empty. */
    private static Object guard(String name, List<Object> a, Body body) {
        try {
            Object r = body.run(a);
            if (r == MathArgs.MASKED) {
                return Values.mask();
            }
            if (r instanceof Double d) {
                return d.isNaN() || d.isInfinite() ? null : Values.normalise(d);
            }
            return r;
        } catch (IllegalArgumentException | MathException e) {
            throw OnceAggregates.error(name, e.getMessage());
        }
    }

    private static double number(String fn, int arg, Object v) {
        Object s = MathArgs.scalar(fn, arg, v);
        if (s == null || s == MathArgs.MASKED) {
            throw OnceAggregates.error(fn, "argument " + arg + " is empty");
        }
        return (Double) s;
    }

    private static int whole(String fn, int arg, Object v, int min, int max) {
        double d = number(fn, arg, v);
        if (d != Math.rint(d) || d < min || d > max) {
            throw OnceAggregates.error(fn, "argument " + arg + " must be a whole number from " + min + " to " + max);
        }
        return (int) d;
    }

    private static Object one(String fn, List<Object> a, OneList f) {
        Object x = MathArgs.numbers(fn, 1, a.get(0));
        return x == null || x == MathArgs.MASKED ? x : (Object) f.of(Vec.of((double[]) x));
    }

    /** Two unpaired lists: each skips its nulls. */
    private static Object two(String fn, List<Object> a, TwoLists f) {
        Object x = MathArgs.numbers(fn, 1, a.get(0));
        Object y = MathArgs.numbers(fn, 2, a.get(1));
        if (x == MathArgs.MASKED || y == MathArgs.MASKED) {
            return MathArgs.MASKED;
        }
        return x == null || y == null ? null : (Object) f.of(Vec.of((double[]) x), Vec.of((double[]) y));
    }

    /** Two paired lists: the pairs where both are present. */
    private static Object pair(String fn, List<Object> a, TwoLists f) {
        Object p = MathArgs.pairs(fn, a.get(0), a.get(1));
        if (p == null || p == MathArgs.MASKED) {
            return p;
        }
        double[][] xy = (double[][]) p;
        return f.of(Vec.of(xy[0]), Vec.of(xy[1]));
    }

    private static Object tTest(List<Object> a) {
        int tails = a.size() > 2 ? whole("t_test", 3, a.get(2), 1, 2) : 2;
        int type = a.size() > 3 ? whole("t_test", 4, a.get(3), 1, 3) : 2;
        TwoLists f = switch (type) {
            case 1 -> (x, y) -> HypothesisTests.pairedTTest(x, y, Alternative.TWO_SIDED).pValue();
            case 2 -> (x, y) -> HypothesisTests.pooledTTest(x, y, Alternative.TWO_SIDED).pValue();
            default -> (x, y) -> HypothesisTests.welchTTest(x, y, Alternative.TWO_SIDED).pValue();
        };
        Object p = type == 1 ? pair("t_test", a, f) : two("t_test", a, f);
        return p instanceof Double d && tails == 1 ? (Object) (d / 2) : p;
    }

    private static Object zTest(List<Object> a) {
        Object x = MathArgs.numbers("z_test", 1, a.get(0));
        if (x == MathArgs.MASKED) {
            return x;
        }
        double mu0 = number("z_test", 2, a.get(1));
        double sigma = a.size() > 2 ? number("z_test", 3, a.get(2)) : Double.NaN;
        return x == null ? null : (Object) HypothesisTests.zTest(Vec.of((double[]) x), mu0, sigma, Alternative.GREATER).pValue();
    }

    private static Object winsorize(List<Object> a) {
        Object s = Values.simplify(a.get(0));
        if (s == null) {
            return null;
        }
        double p = number("winsorize", 2, a.get(1));
        Object nums = MathArgs.numbers("winsorize", 1, s);
        if (nums == MathArgs.MASKED || nums == null) {
            return nums;
        }
        double[] w = Robust.winsorise(Vec.of((double[]) nums), p);
        Node list = (Node) s;
        List<Node> out = new ArrayList<>(list.size());
        int k = 0;
        for (int i = 0; i < list.size(); i++) {
            Object e = Values.simplify(list.get(i));
            out.add(e == null ? Node.nullValue() : Node.of(Values.normalise(w[k++])));
        }
        return Node.list(out);
    }

    private static Object ewma(List<Object> a) {
        Object s = Values.simplify(a.get(0));
        if (s == null) {
            return null;
        }
        double alpha = number("ewma", 2, a.get(1));
        Object nums = MathArgs.numbers("ewma", 1, s);
        if (nums == MathArgs.MASKED || nums == null) {
            return nums;
        }
        double[] x = (double[]) nums;
        if (x.length != ((Node) s).size()) {
            throw OnceAggregates.error("ewma", "ewma needs a value at every position");
        }
        double[] y = Series.ewma(Vec.of(x), alpha);
        List<Node> out = new ArrayList<>(y.length);
        for (double d : y) {
            out.add(Double.isNaN(d) || Double.isInfinite(d) ? Node.nullValue() : Node.of(Values.normalise(d)));
        }
        return Node.list(out);
    }

    private static Object autocorr(List<Object> a) {
        Object nums = MathArgs.numbers("autocorr", 1, a.get(0));
        if (nums == MathArgs.MASKED || nums == null) {
            return nums;
        }
        double[] x = (double[]) nums;
        int lag = whole("autocorr", 2, a.get(1), 1, Math.max(1, x.length - 1));
        if (lag > x.length - 1) {
            throw OnceAggregates.error("autocorr", "the lag must be a whole number from 1 to " + (x.length - 1));
        }
        return Series.autocorrelation(Vec.of(x), lag)[lag];
    }

    private static Distribution distribution(boolean gev, double mu, double sigma, double xi) {
        return gev ? Distributions.gev(mu, sigma, xi) : Distributions.gpd(mu, sigma, xi);
    }

    private static Object dist(String fn, List<Object> a, boolean gev) {
        Object[] v = scalars(fn, a, 4);
        if (v == null || v[0] == MathArgs.MASKED) {
            return v == null ? null : MathArgs.MASKED;
        }
        Distribution d = distribution(gev, (double) v[1], (double) v[2], (double) v[3]);
        return Values.truthy(a.get(4)) ? d.cdf((double) v[0]) : d.pdf((double) v[0]);
    }

    private static Object inv(String fn, List<Object> a, boolean gev) {
        Object[] v = scalars(fn, a, 4);
        if (v == null || v[0] == MathArgs.MASKED) {
            return v == null ? null : MathArgs.MASKED;
        }
        return distribution(gev, (double) v[1], (double) v[2], (double) v[3]).quantile((double) v[0]);
    }

    /** The first {@code n} arguments as numbers; null when one is empty; the first element MASKED when one is masked. */
    private static Object[] scalars(String fn, List<Object> a, int n) {
        Object[] out = new Object[n];
        for (int i = 0; i < n; i++) {
            Object s = MathArgs.scalar(fn, i + 1, a.get(i));
            if (s == MathArgs.MASKED) {
                return new Object[] {MathArgs.MASKED};
            }
            if (s == null) {
                return null;
            }
            out[i] = s;
        }
        return out;
    }
}
