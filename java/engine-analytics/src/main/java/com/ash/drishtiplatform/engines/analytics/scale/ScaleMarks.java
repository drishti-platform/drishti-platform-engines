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

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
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
 * The page-side marks come from the same object: {@code asOf} (the date the figures are as of, ISO), {@code staleSince} (epoch milliseconds: when
 * the data last refreshed, for a live source that has fallen behind its {@code stale-after}), {@code count} (rows left after the filters) and
 * {@code highlighted} (the labels of the panel's own marks the Sutra highlights). They are present only when known; the server computes them all.
 * {@code partial} says a cap or a time budget cut the answer; {@code cut} and {@code reason} say what and why in words. {@code thinned}
 * says points were left out of a chart series, how many in and out, by which method, and {@code rule} says it in words.
 */
public final class ScaleMarks {

    /**
     * The names of every mark, in one place: {@code toMap} writes them and the browser's {@code MARK_NAMES} (Elements, drishti-linked) holds exactly
     * these; a test on each side keeps the two lists equal.
     */
    public static final class Names {
        public static final String PARTIAL = "partial";
        public static final String CAP = "cap";
        public static final String ROWS_SEEN = "rowsSeen";
        public static final String CUT = "cut";
        public static final String REASON = "reason";
        public static final String WHY = "why";
        public static final String ORDER = "order";
        public static final String THINNED = "thinned";
        public static final String THINNED_IN = "thinnedIn";
        public static final String THINNED_OUT = "thinnedOut";
        public static final String METHOD = "method";
        public static final String RULE = "rule";
        public static final String AS_OF = "asOf";
        public static final String STALE_SINCE = "staleSince";
        public static final String COUNT = "count";
        public static final String HIGHLIGHTED = "highlighted";
        /** Every name, in the order {@code toMap} writes them. */
        public static final List<String> ALL = List.of(PARTIAL, CAP, ROWS_SEEN, CUT, REASON, WHY, ORDER, THINNED, THINNED_IN, THINNED_OUT, METHOD, RULE,
                AS_OF, STALE_SINCE, COUNT, HIGHLIGHTED);

        private Names() {}
    }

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

    private String asOf;
    private Long staleSince;
    private Long count;
    private List<String> highlighted;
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

    /** The date the figures are as of (ISO); blank says nothing. */
    public ScaleMarks asOf(String date) {
        this.asOf = date == null || date.isBlank() ? null : date;
        return this;
    }

    /** When the data last refreshed, for a live source that has fallen behind; null says nothing (the source is not stale). */
    public ScaleMarks staleSince(Instant since) {
        this.staleSince = since == null ? null : since.toEpochMilli();
        return this;
    }

    /** Rows left after the filters. */
    public ScaleMarks count(long rows) {
        this.count = rows;
        return this;
    }

    /** The labels of the panel's own marks that the Sutra highlights, in the order the panel draws them; none says nothing. */
    public ScaleMarks highlighted(List<String> labels) {
        this.highlighted = labels == null || labels.isEmpty() ? null : List.copyOf(labels);
        return this;
    }

    /** Marks {@code marks} (a map written by {@link #toMap}) stale since {@code since}; a null instant leaves it as it is. */
    public static void stampStale(Map<String, Object> marks, Instant since) {
        if (marks != null && since != null) {
            marks.put(Names.STALE_SINCE, since.toEpochMilli());
        }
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
        m.put(Names.PARTIAL, partial != null);
        if (partial != null) {
            m.put(Names.CAP, partial.cap());
            m.put(Names.ROWS_SEEN, partial.rowsSeen());
            m.put(Names.CUT, partial.cut());
            m.put(Names.REASON, partial.reason() == Reason.ROW_CAP ? "row-cap" : "time-budget");
            m.put(Names.WHY, partial.why());
        }
        if (order != null) {
            m.put(Names.ORDER, order);
        }
        m.put(Names.THINNED, thinned());
        if (thinned()) {
            m.put(Names.THINNED_IN, in);
            m.put(Names.THINNED_OUT, out);
            m.put(Names.METHOD, String.join("+", methods));
            m.put(Names.RULE, thinnedSeries == 1 ? rules.iterator().next() : thinnedSeries + " series thinned (" + String.join("+", methods) + "): "
                    + thinnedIn + " points to " + thinnedOut);
        }
        if (asOf != null) {
            m.put(Names.AS_OF, asOf);
        }
        if (staleSince != null) {
            m.put(Names.STALE_SINCE, staleSince);
        }
        if (count != null) {
            m.put(Names.COUNT, count);
        }
        if (highlighted != null) {
            m.put(Names.HIGHLIGHTED, highlighted);
        }
        return m;
    }
}
