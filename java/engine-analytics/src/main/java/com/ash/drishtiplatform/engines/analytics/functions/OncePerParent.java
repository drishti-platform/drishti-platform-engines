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
package com.ash.drishtiplatform.engines.analytics.functions;

import com.ash.drishtiplatform.api.analytics.Batch;
import com.ash.drishtiplatform.api.analytics.Kind;
import com.ash.drishtiplatform.api.analytics.preview.SqlAggFunction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A coarser figure in a finer view, counted once per parent (ARCHITECTURE.md section 26.4, rule 2): {@code sum_once(x, p)},
 * {@code count_once(x, p)} and {@code avg_once(x, p)}. In a leg-grain view a trade's {@code QUANTITY} repeats on each of its legs; these
 * take each parent's ({@code p}, the trade's id) value once per cell, so a trade with three legs adds its quantity once. Holistic: the
 * state is the cell's parents and their values, exact from the cell's own rows. The pivot engine writes them when a view asks
 * {@code sum(QUANTITY)} at a finer grain; a person never has to.
 *
 * <p>One rule, in the rows path and the SQL path alike: a parent's value is the same on each of its children. A parent that carries two
 * different values is a data error, never summed and never picked: the figure of {@code sum_once} and {@code avg_once} is empty and
 * {@link #note} says "needs one value per parent: n parents carry m values" (n the parents with a value, m their distinct (parent, value)
 * pairs). {@code count_once} counts parents and never conflicts.
 */
public final class OncePerParent implements SqlAggFunction<Object>, StateNote {

    private static final char PLAIN = '\u0001';
    private static final char CONFLICTING = '\u0002';
    private static final char COUNTED = '\u0003';

    private final String name;

    /**
     * The cell's parents and their values. A parent's smallest value is {@code first}; the further distinct values of a parent that carries
     * more than one are in {@code more}, so the state does not depend on the order the rows came in or the order states were merged.
     */
    static final class Parents {
        final Map<String, Double> first = new HashMap<>();
        final Map<String, TreeSet<Double>> more = new HashMap<>();

        void add(String parent, double v) {
            double value = v + 0.0;                                      // -0.0 and 0.0 are one value
            Double have = first.putIfAbsent(parent, value);
            if (have == null || Double.compare(have, value) == 0) {
                return;
            }
            if (value < have) {
                first.put(parent, value);
                value = have;
            }
            more.computeIfAbsent(parent, k -> new TreeSet<>()).add(value);
        }

        long values() {
            long n = first.size();
            for (TreeSet<Double> t : more.values()) {
                n += t.size();
            }
            return n;
        }

        boolean conflicts() {
            return !more.isEmpty();
        }

        Parents copy() {
            Parents p = new Parents();
            p.first.putAll(first);
            more.forEach((k, v) -> p.more.put(k, new TreeSet<>(v)));
            return p;
        }
    }

    /** A cell the SQL path found with parents that carry several values (the counts, not the values: the figure is empty). */
    record Conflict(long parents, long values) {}

    /** @param name {@code sum_once}, {@code count_once} or {@code avg_once} */
    public OncePerParent(String name) {
        if (!List.of("sum_once", "count_once", "avg_once").contains(name)) {
            throw new IllegalArgumentException("no once-per-parent function " + name);
        }
        this.name = name;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Kind kind() {
        return Kind.HOLISTIC;
    }

    @Override
    public int inputs() {
        return 2;
    }

    @Override
    public boolean numeric() {
        return false;
    }

    @Override
    public Object start() {
        return new Parents();
    }

    private static Double number(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            double d = Double.parseDouble(s.strip());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public Object add(Object s, Batch b) {
        Parents m = (Parents) s;
        String[] x = b.text(0);
        String[] p = b.text(1);
        for (int i = 0; i < b.rows(); i++) {
            Double v = number(x[i]);
            if (v != null && p[i] != null) {
                m.add(p[i], v);
            }
        }
        return m;
    }

    @Override
    public Object merge(Object a, Object b) {
        if (!(a instanceof Parents x) || !(b instanceof Parents y)) {
            throw new IllegalStateException(name + " is holistic: a figure computed by the engine is never merged");
        }
        Parents out = x.copy();
        y.first.forEach(out::add);
        y.more.forEach((p, vs) -> vs.forEach(v -> out.add(p, v)));
        return out;
    }

    @Override
    public Double finish(Object s) {
        if (s instanceof Final f) {
            return f.value();
        }
        if (s instanceof Conflict) {
            return null;
        }
        Parents m = (Parents) s;
        if ("count_once".equals(name)) {
            return (double) m.first.size();
        }
        if (m.first.isEmpty() || m.conflicts()) {
            return null;
        }
        double sum = 0;
        double c = 0;
        for (double v : new TreeMap<>(m.first).values()) {          // a fixed order: the same figure whatever the merge order
            double y = v - c;
            double t = sum + y;
            c = (t - sum) - y;
            sum = t;
        }
        return "sum_once".equals(name) ? sum : sum / m.first.size();
    }

    /** The words of a parent that carries two values: the same in the rows path, the SQL path and a Sutra. */
    public static String conflict(String name, long parents, long values) {
        return name + " needs one value per parent: " + parents + (parents == 1 ? " parent carries " : " parents carry ") + values + " values";
    }

    @Override
    public String note(Object state) {
        if (state instanceof Conflict c) {
            return conflict(name, c.parents(), c.values());
        }
        return state instanceof Parents m && m.conflicts() && !"count_once".equals(name) ? conflict(name, m.first.size(), m.values()) : null;
    }

    @Override
    public byte[] encode(Object s) {
        if (s instanceof Final f) {
            return f.encode();
        }
        if (s instanceof Conflict c) {
            return (String.valueOf(COUNTED) + c.parents() + "," + c.values()).getBytes(StandardCharsets.UTF_8);
        }
        Parents m = (Parents) s;
        StringBuilder b = new StringBuilder().append(m.conflicts() ? CONFLICTING : PLAIN);
        new TreeMap<>(m.first).forEach((k, v) -> {
            String key = k.replace("\u0000", "");
            b.append(key).append('\u0000').append(v).append('\u0000');
            for (double w : m.more.getOrDefault(k, new TreeSet<>())) {
                b.append(key).append('\u0000').append(w).append('\u0000');
            }
        });
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public Object decode(byte[] b) {
        if (b[0] == Final.TAG) {
            return Final.decode(b);
        }
        String text = new String(b, 1, b.length - 1, StandardCharsets.UTF_8);
        if (b[0] == COUNTED) {
            String[] n = text.split(",");
            return new Conflict(Long.parseLong(n[0]), Long.parseLong(n[1]));
        }
        Parents out = new Parents();
        String[] parts = text.split("\u0000");
        for (int i = 0; i + 1 < parts.length; i += 2) {
            out.add(parts[i], Double.parseDouble(parts[i + 1]));
        }
        return out;
    }

    @Override
    public long bytes(Object s) {
        if (s instanceof Parents m) {
            return 48 + 64L * m.values();
        }
        return 32;
    }

    @Override
    public List<String> sqlState(List<String> in) {
        String x = "TRY_CAST(" + in.get(0) + " AS DOUBLE)";
        String p = "CAST(" + in.get(1) + " AS VARCHAR)";
        String pairs = "list_distinct(list(struct_pack(p := " + p + ", v := " + x + ")) FILTER (WHERE " + x + " IS NOT NULL AND " + p
                + " IS NOT NULL))";
        String sum = "list_sum(list_transform(" + pairs + ", lambda e: e.v))";
        String count = "count(DISTINCT CASE WHEN " + x + " IS NOT NULL THEN " + p + " END)";
        return switch (name) {
            case "count_once" -> List.of(count);
            default -> List.of(sum, "coalesce(len(" + pairs + "), 0)", count);       // the sum, the distinct (parent, value) pairs, the parents
        };
    }

    @Override
    public Object fromSql(Object[] r) {
        Double a = r[0] instanceof Number n ? n.doubleValue() : null;
        if ("count_once".equals(name)) {
            return new Final(a == null ? 0.0 : a);
        }
        long values = r[1] instanceof Number n ? n.longValue() : 0;
        long parents = r[2] instanceof Number n ? n.longValue() : 0;
        if (values > parents) {
            return new Conflict(parents, values);
        }
        if ("avg_once".equals(name)) {
            return new Final(a == null || parents == 0 ? null : a / parents);
        }
        return new Final(a);
    }
}
