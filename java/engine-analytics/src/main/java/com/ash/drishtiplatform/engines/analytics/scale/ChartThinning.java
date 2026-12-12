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
package com.ash.drishtiplatform.engines.analytics.scale;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The one thinning of chart series (large-data targets: a chart draws at most {@link #DEFAULT_BUDGET} points a series). Every visual kind
 * goes through {@link ChartAsk}, which calls these; no visual has a copy. Pure and deterministic: the same input gives the same kept points,
 * ties broken by position, never by hash or time.
 *
 * <ul>
 *   <li>{@link #lttb}: Largest-Triangle-Three-Buckets, for lines: keeps the shape the eye follows;</li>
 *   <li>{@link #minMax}: the lowest and highest point of each bucket, for areas and scatters: keeps the envelope;</li>
 *   <li>{@link #topN}: the N largest categories by absolute value, for bars, pies and the like; the rest become one honest "other".</li>
 * </ul>
 * A series within its budget is returned whole and marked not thinned.
 */
public final class ChartThinning {

    /** Points a series may hold before it is thinned (the large-data target, C1). */
    public static final int DEFAULT_BUDGET = 2_000;
    /** The fewest points a thinned series keeps (first, last and one of each bucket). */
    public static final int MIN_BUDGET = 4;

    private ChartThinning() {}

    /** The indices (ascending) of the points kept by LTTB; all indices when {@code n <= threshold}. x must be ascending. */
    public static int[] lttb(double[] x, double[] y, int threshold) {
        int n = x.length;
        int t = Math.max(MIN_BUDGET, threshold);
        if (n <= t) {
            return range(n);
        }
        int[] kept = new int[t];
        int k = 0;
        kept[k++] = 0;
        double every = (double) (n - 2) / (t - 2);
        int a = 0;
        for (int i = 0; i < t - 2; i++) {
            int nextStart = (int) Math.floor((i + 1) * every) + 1;
            int nextEnd = Math.min((int) Math.floor((i + 2) * every) + 1, n);
            double avgX = 0;
            double avgY = 0;
            int len = Math.max(1, nextEnd - nextStart);
            for (int j = nextStart; j < nextStart + len && j < n; j++) {
                avgX += x[j];
                avgY += y[j];
            }
            avgX /= len;
            avgY /= len;
            int start = (int) Math.floor(i * every) + 1;
            int end = Math.min((int) Math.floor((i + 1) * every) + 1, n - 1);
            double best = -1;
            int pick = start;
            for (int j = start; j < end; j++) {
                double area = Math.abs((x[a] - avgX) * (y[j] - y[a]) - (x[a] - x[j]) * (avgY - y[a]));
                if (area > best) {
                    best = area;
                    pick = j;
                }
            }
            kept[k++] = pick;
            a = pick;
        }
        kept[k++] = n - 1;
        return kept;
    }

    /** The indices (ascending) of the first and last point and the lowest and highest of each bucket; all when {@code n <= threshold}. */
    public static int[] minMax(double[] x, double[] y, int threshold) {
        int n = x.length;
        int t = Math.max(MIN_BUDGET, threshold);
        if (n <= t) {
            return range(n);
        }
        int buckets = Math.max(1, (t - 2) / 2);
        int interior = n - 2;
        java.util.TreeSet<Integer> kept = new java.util.TreeSet<>();
        kept.add(0);
        kept.add(n - 1);
        for (int b = 0; b < buckets; b++) {
            int from = 1 + (int) ((long) interior * b / buckets);
            int to = 1 + (int) ((long) interior * (b + 1) / buckets);
            if (from >= to) {
                continue;
            }
            int lo = from;
            int hi = from;
            for (int j = from + 1; j < to; j++) {
                if (y[j] < y[lo]) {
                    lo = j;
                }
                if (y[j] > y[hi]) {
                    hi = j;
                }
            }
            kept.add(lo);
            kept.add(hi);
        }
        return kept.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * The indices of the {@code n} largest categories by absolute value, largest first; equal values go by label, then by position, so the
     * order is the same on every ask. NaN counts as the smallest. All indices (in the same order) when there are no more than {@code n}.
     */
    public static int[] topN(String[] labels, double[] values, int n) {
        Integer[] order = new Integer[values.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Comparator<Integer> by = Comparator.<Integer>comparingDouble(i -> Double.isNaN(values[i]) ? -1 : -Math.abs(values[i]))
                .thenComparing(i -> labels[i] == null ? "" : labels[i]).thenComparingInt(i -> i);
        Arrays.sort(order, by);
        int m = Math.min(Math.max(1, n), order.length);
        int[] out = new int[m];
        for (int i = 0; i < m; i++) {
            out[i] = order[i];
        }
        return out;
    }

    /** The values at the given indices. */
    public static double[] take(double[] v, int[] at) {
        double[] out = new double[at.length];
        for (int i = 0; i < at.length; i++) {
            out[i] = v[at[i]];
        }
        return out;
    }

    /** What a thinning did, as the mark that goes with the series. */
    public record Thinned(long in, long out, String method, String rule) {
        /** True when points were left out. */
        public boolean thinned() {
            return out < in;
        }
    }

    /** The words of the rule, for the status line of a panel. */
    public static String rule(String method, long in, long out) {
        return switch (method) {
            case "lttb" -> "line thinned to " + out + " of " + in + " points, keeping its shape (largest-triangle-three-buckets)";
            case "minmax" -> "thinned to " + out + " of " + in + " points: the lowest and highest of each slice are kept";
            case "top-n" -> "the " + (out - 1) + " largest of " + in + " categories shown; the rest are one 'other'";
            case "m4" -> "drawn from " + in + " rows as at most four points a pixel column (first, last, lowest, highest)";
            default -> "thinned to " + out + " of " + in + " points (" + method + ")";
        };
    }

    private static int[] range(int n) {
        int[] r = new int[n];
        for (int i = 0; i < n; i++) {
            r[i] = i;
        }
        return r;
    }

    /** A list of the given indices' items, in index order. */
    public static <T> List<T> pick(List<T> items, int[] at) {
        List<T> out = new ArrayList<>(at.length);
        for (int i : at) {
            out.add(items.get(i));
        }
        return out;
    }
}
