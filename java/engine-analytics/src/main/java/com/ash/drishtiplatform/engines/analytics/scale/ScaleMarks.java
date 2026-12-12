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

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The honest marks an answer carries when a figure set was cut or thinned (linked and live design, section 1: caps with honest marks; the
 * browser's status line shows them). One shape for every answer:
 *
 * <pre>
 * {partial: bool, cap, rowsSeen, cut, reason, order,       // present when partial (cut) or when an order was applied
 *  thinned: bool, thinnedIn, thinnedOut, method, rule}     // present when thinned
 * </pre>
 * {@code partial} says a cap or a time budget cut the answer; {@code cut} and {@code reason} say what and why in words. {@code thinned}
 * says points were left out of a chart series, how many in and out, by which method, and {@code rule} says it in words.
 */
public final class ScaleMarks {

    /** Why an answer is partial. */
    public enum Reason { ROW_CAP, TIME_BUDGET }

    /** A cut: what was kept of what was seen, and why. */
    public record Partial(Reason reason, long cap, long rowsSeen, String cut, String why) {

        /** A row cap: the answer holds the first {@code cap} of {@code rowsSeen} rows. */
        public static Partial rowCap(long cap, long rowsSeen, String what) {
            return new Partial(Reason.ROW_CAP, cap, rowsSeen, "only the first " + Math.min(cap, rowsSeen) + " of " + rowsSeen + " " + what
                    + " are shown", "a request returns at most " + cap + " " + what + " (the row cap)");
        }

        /** A time budget: the answer holds what was read in {@code budgetMs} ms. */
        public static Partial timeBudget(long budgetMs, long rowsRead, long rowsSeen, String what) {
            return new Partial(Reason.TIME_BUDGET, rowsRead, rowsSeen, "only " + rowsRead + " of " + rowsSeen + " " + what
                    + " were read before the time budget ended", "the time budget of " + budgetMs + " ms ran out");
        }
    }

    private Partial partial;
    private String order;
    private long in;
    private long out;
    private final Set<String> methods = new LinkedHashSet<>();
    private final Set<String> rules = new LinkedHashSet<>();
    private int thinnedSeries;
    private long thinnedIn;
    private long thinnedOut;

    public static ScaleMarks of() {
        return new ScaleMarks();
    }

    /** This answer was cut. */
    public ScaleMarks cut(Partial p) {
        this.partial = p;
        return this;
    }

    /** The fixed order the rows came in (when the query gave none). */
    public ScaleMarks order(String words) {
        this.order = words;
        return this;
    }

    /** A series (or the categories of a chart) was thinned or kept whole; several add up. */
    public ScaleMarks series(ChartThinning.Thinned t) {
        in += t.in();
        out += t.out();
        if (t.thinned()) {
            methods.add(t.method());
            rules.add(t.rule());
            thinnedSeries++;
            thinnedIn += t.in();
            thinnedOut += t.out();
        }
        return this;
    }

    /** True when points were left out. */
    public boolean thinned() {
        return out < in;
    }

    /** True when a cap or budget cut the answer. */
    public boolean partial() {
        return partial != null;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("partial", partial != null);
        if (partial != null) {
            m.put("cap", partial.cap());
            m.put("rowsSeen", partial.rowsSeen());
            m.put("cut", partial.cut());
            m.put("reason", partial.reason() == Reason.ROW_CAP ? "row-cap" : "time-budget");
            m.put("why", partial.why());
        }
        if (order != null) {
            m.put("order", order);
        }
        m.put("thinned", thinned());
        if (thinned()) {
            m.put("thinnedIn", in);
            m.put("thinnedOut", out);
            m.put("method", String.join("+", methods));
            m.put("rule", thinnedSeries == 1 ? rules.iterator().next() : thinnedSeries + " series thinned (" + String.join("+", methods) + "): "
                    + thinnedIn + " points to " + thinnedOut);
        }
        return m;
    }
}
