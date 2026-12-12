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

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A chart's series from a pivot answer, thinned once, the same way for every visual kind (no visual keeps its own thinning). The pivot has
 * already aggregated on the server; this cuts what a chart cannot draw: a line or an area past its budget is thinned (LTTB for lines,
 * lowest and highest of each slice for areas and scatters), a categorical chart (bars, pies, treemaps, funnels and the rest) shows its top
 * N with one honest "other". The answer carries {@link ScaleMarks}; nothing is thinned without saying so.
 *
 * <p>Request ({@code chart}): {@code {kind, measure (label or index; default the first), budget (points a series, default 2,000),
 * topN (categories, default 50), highlight (labels the Sutra highlights; the marks name those the chart draws)}}.
 */
public final class ChartAsk {

    /** Visual kinds drawn along an axis; every other kind is categorical. */
    private static final Set<String> LINES = Set.of("line", "timeline", "sparkline", "stepline");
    private static final Set<String> ENVELOPES = Set.of("area", "stackedarea", "scatter");
    /** Categories a categorical chart shows before the rest become "other". */
    public static final int DEFAULT_TOP_N = 50;

    private ChartAsk() {}

    /** The method a visual kind is thinned by: {@code lttb}, {@code minmax} or {@code top-n}. */
    public static String methodOf(String kind) {
        String k = kind == null ? "" : kind.toLowerCase(java.util.Locale.ROOT).replace("-", "").replace("_", "");
        return LINES.contains(k) ? "lttb" : ENVELOPES.contains(k) ? "minmax" : "top-n";
    }

    /** The chart of a pivot answer ({@code PivotCore.query}) as the request's {@code chart} map says. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> of(Map<String, Object> answer, Map<String, Object> chart) {
        Map<String, Object> req = chart == null ? Map.of() : chart;
        String kind = req.get("kind") == null ? "bar" : String.valueOf(req.get("kind"));
        int budget = num(req.get("budget"), ChartThinning.DEFAULT_BUDGET, ChartThinning.MIN_BUDGET, 1_000_000);
        int topN = num(req.get("topN"), DEFAULT_TOP_N, 1, 1_000_000);
        List<Map<String, Object>> measures = (List<Map<String, Object>>) answer.getOrDefault("measures", List.of());
        int mi = measureIndex(measures, req.get("measure"));
        String label = mi < measures.size() ? String.valueOf(measures.get(mi).get("label")) : "";
        boolean additive = mi < measures.size() && Boolean.TRUE.equals(measures.get(mi).get("plainSum"));

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : (List<Map<String, Object>>) answer.getOrDefault("rows", List.of())) {
            String k = String.valueOf(r.get("kind"));
            if ("node".equals(k) || "others".equals(k)) {
                rows.add(r);
            }
        }
        List<Map<String, Object>> cols = new ArrayList<>();
        for (Map<String, Object> c : (List<Map<String, Object>>) answer.getOrDefault("columns", List.of())) {
            String k = String.valueOf(c.get("kind"));
            if ("node".equals(k) || "others".equals(k)) {
                cols.add(c);
            }
        }
        if (cols.isEmpty()) {
            for (Map<String, Object> c : (List<Map<String, Object>>) answer.getOrDefault("columns", List.of())) {
                if ("grand".equals(c.get("kind"))) {
                    cols.add(c);
                }
            }
        }
        Map<String, Map<String, Object>> cells = (Map<String, Map<String, Object>>) answer.getOrDefault("cells", Map.of());
        String[] xs = new String[rows.size()];
        for (int i = 0; i < xs.length; i++) {
            Object n = rows.get(i).get("name");
            xs[i] = n != null ? String.valueOf(n) : String.valueOf(rows.get(i).get("label"));
        }
        double[][] y = new double[cols.size()][xs.length];
        for (int s = 0; s < cols.size(); s++) {
            for (int i = 0; i < xs.length; i++) {
                Map<String, Object> cell = cells.get(rows.get(i).get("key") + "|" + cols.get(s).get("key"));
                y[s][i] = figure(cell, label);
            }
        }
        String method = methodOf(kind);
        ScaleMarks marks = ScaleMarks.of();
        List<Map<String, Object>> series = new ArrayList<>();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", kind);
        out.put("source", answer.get("source"));
        out.put("date", answer.get("date"));
        out.put("version", answer.get("version"));
        out.put("measure", label);
        out.put("method", method);
        if ("top-n".equals(method)) {
            categorical(xs, y, cols, topN, additive, marks, series, out);
        } else {
            double[] ax = axis(xs);
            for (int s = 0; s < cols.size(); s++) {
                series.add(along(name(cols.get(s)), method, ax, xs, y[s], budget, marks));
            }
        }
        out.put("series", series);
        Object date = answer.get("date");
        marks.asOf(date == null ? null : String.valueOf(date));
        long rowsAfterFilters = rowCount(answer);
        if (rowsAfterFilters >= 0) {
            marks.count(rowsAfterFilters);
        }
        marks.highlighted(highlighted(req.get("highlight"), series, out));
        out.put("marks", marks.toMap());
        return out;
    }

    /**
     * The rows left after the filters: the member rows of the grand cell, or (one level on each axis) of the plotted cells; -1 when the answer
     * cannot say (deeper trees would count a row at every level).
     */
    @SuppressWarnings("unchecked")
    static long rowCount(Map<String, Object> answer) {
        Map<String, Map<String, Object>> cells = (Map<String, Map<String, Object>>) answer.getOrDefault("cells", Map.of());
        List<Map<String, Object>> rs = (List<Map<String, Object>>) answer.getOrDefault("rows", List.of());
        List<Map<String, Object>> cs = (List<Map<String, Object>>) answer.getOrDefault("columns", List.of());
        for (Map<String, Object> r : rs) {
            for (Map<String, Object> c : cs) {
                if ("grand".equals(r.get("kind")) && "grand".equals(c.get("kind"))) {
                    Map<String, Object> cell = cells.get(r.get("key") + "|" + c.get("key"));
                    if (cell != null && cell.get("members") instanceof Number n) {
                        return n.longValue();
                    }
                }
            }
        }
        if (((List<?>) answer.getOrDefault("rowDimensions", List.of())).size() > 1 || ((List<?>) answer.getOrDefault("columnDimensions", List.of())).size() > 1) {
            return -1;
        }
        long total = 0;
        boolean any = false;
        for (Map<String, Object> r : rs) {
            if (!"node".equals(r.get("kind")) && !"others".equals(r.get("kind"))) {
                continue;
            }
            for (Map<String, Object> c : cs) {
                if (!"node".equals(c.get("kind")) && !"others".equals(c.get("kind"))) {
                    continue;
                }
                Map<String, Object> cell = cells.get(r.get("key") + "|" + c.get("key"));
                if (cell != null && cell.get("members") instanceof Number n) {
                    total += n.longValue();
                    any = true;
                }
            }
        }
        return any ? total : -1;
    }

    /** The plotted labels (in the order the chart draws them) that the request's {@code highlight} names. */
    @SuppressWarnings("unchecked")
    private static List<String> highlighted(Object want, List<Map<String, Object>> series, Map<String, Object> out) {
        if (!(want instanceof List<?> l) || l.isEmpty()) {
            return List.of();
        }
        Set<String> names = new java.util.HashSet<>();
        l.forEach(o -> names.add(String.valueOf(o)));
        java.util.LinkedHashSet<String> drawn = new java.util.LinkedHashSet<>();
        if (out.get("x") instanceof List<?> x) {
            x.forEach(o -> drawn.add(String.valueOf(o)));
        }
        for (Map<String, Object> s : series) {
            if (s.get("x") instanceof List<?> x) {
                x.forEach(o -> drawn.add(String.valueOf(o)));
            }
        }
        List<String> hit = new ArrayList<>();
        for (String d : drawn) {
            if (names.contains(d)) {
                hit.add(d);
            }
        }
        return hit;
    }

    private static void categorical(String[] xs, double[][] y, List<Map<String, Object>> cols, int topN, boolean additive, ScaleMarks marks,
            List<Map<String, Object>> series, Map<String, Object> out) {
        double[] total = new double[xs.length];
        for (double[] s : y) {
            for (int i = 0; i < xs.length; i++) {
                total[i] += Double.isNaN(s[i]) ? 0 : s[i];
            }
        }
        int[] keep = ChartThinning.topN(xs, total, topN);
        int rest = xs.length - keep.length;
        List<String> labels = new ArrayList<>();
        for (int i : keep) {
            labels.add(xs[i]);
        }
        boolean other = rest > 0;
        if (other) {
            labels.add("other");
        }
        out.put("x", labels);
        for (int s = 0; s < y.length; s++) {
            List<Object> v = new ArrayList<>();
            boolean[] kept = new boolean[xs.length];
            for (int i : keep) {
                kept[i] = true;
                v.add(Double.isNaN(y[s][i]) ? null : y[s][i]);
            }
            if (other) {
                double sum = 0;
                boolean any = false;
                for (int i = 0; i < xs.length; i++) {
                    if (!kept[i] && !Double.isNaN(y[s][i])) {
                        sum += y[s][i];
                        any = true;
                    }
                }
                v.add(additive && any ? (Object) sum : null);      // a figure that does not add is never summed into "other"
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name(cols.get(s)));
            m.put("y", v);
            series.add(m);
        }
        long outCount = labels.size();
        marks.series(new ChartThinning.Thinned(xs.length, outCount, "top-n", ChartThinning.rule("top-n", xs.length, outCount)));
        if (other) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("categories", rest);
            o.put("additive", additive);
            o.put("note", additive ? "the sum of the " + rest + " categories left out"
                    : "this measure does not add up across categories: 'other' has no figure");
            out.put("other", o);
        }
    }

    private static Map<String, Object> along(String name, String method, double[] ax, String[] xs, double[] y, int budget, ScaleMarks marks) {
        int n = 0;
        for (double v : y) {
            if (!Double.isNaN(v)) {
                n++;
            }
        }
        double[] px = new double[n];
        double[] py = new double[n];
        String[] pl = new String[n];
        int j = 0;
        for (int i = 0; i < y.length; i++) {
            if (!Double.isNaN(y[i])) {
                px[j] = ax[i];
                py[j] = y[i];
                pl[j++] = xs[i];
            }
        }
        int[] at = "lttb".equals(method) ? ChartThinning.lttb(px, py, budget) : ChartThinning.minMax(px, py, budget);
        List<String> labels = new ArrayList<>(at.length);
        List<Double> values = new ArrayList<>(at.length);
        for (int i : at) {
            labels.add(pl[i]);
            values.add(py[i]);
        }
        marks.series(new ChartThinning.Thinned(n, at.length, method, ChartThinning.rule(method, n, at.length)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("x", labels);
        m.put("y", values);
        m.put("nulls", y.length - n);
        return m;
    }

    /** The axis positions of the labels: ISO dates by day, numbers by value, anything else (or not ascending) by position. */
    static double[] axis(String[] xs) {
        double[] a = new double[xs.length];
        boolean dates = xs.length > 0;
        boolean numbers = xs.length > 0;
        for (int i = 0; i < xs.length && (dates || numbers); i++) {
            double d = Double.NaN;
            if (dates) {
                try {
                    d = LocalDate.parse(xs[i].length() > 10 ? xs[i].substring(0, 10) : xs[i]).toEpochDay();
                } catch (DateTimeParseException e) {
                    dates = false;
                }
            }
            if (!dates && numbers) {
                try {
                    d = Double.parseDouble(xs[i]);
                } catch (NumberFormatException e) {
                    numbers = false;
                }
            }
            a[i] = d;
        }
        boolean ok = dates || numbers;
        for (int i = 1; ok && i < a.length; i++) {
            ok = a[i] >= a[i - 1];
        }
        if (!ok) {
            for (int i = 0; i < a.length; i++) {
                a[i] = i;
            }
        }
        return a;
    }

    @SuppressWarnings("unchecked")
    private static double figure(Map<String, Object> cell, String label) {
        if (cell == null) {
            return Double.NaN;
        }
        Object raw = ((Map<String, Object>) cell.getOrDefault("raw", Map.of())).get(label);
        Object v = raw != null ? raw : ((Map<String, Object>) cell.getOrDefault("values", Map.of())).get(label);
        return v instanceof Number n && !Double.isNaN(n.doubleValue()) ? n.doubleValue() : Double.NaN;
    }

    private static String name(Map<String, Object> col) {
        Object n = col.get("name");
        return n != null ? String.valueOf(n) : String.valueOf(col.get("label"));
    }

    private static int measureIndex(List<Map<String, Object>> measures, Object want) {
        if (want instanceof Number n) {
            return Math.max(0, Math.min(n.intValue(), Math.max(0, measures.size() - 1)));
        }
        if (want != null) {
            for (int i = 0; i < measures.size(); i++) {
                if (String.valueOf(want).equals(String.valueOf(measures.get(i).get("label")))) {
                    return i;
                }
            }
        }
        return 0;
    }

    private static int num(Object o, int dflt, int min, int max) {
        if (o instanceof Number n) {
            return Math.max(min, Math.min(max, n.intValue()));
        }
        return dflt;
    }
}
