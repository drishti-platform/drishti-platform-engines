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

import com.ash.drishtiplatform.api.analytics.preview.CellKey;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.api.engine.TableSchema;
import com.ash.drishtiplatform.api.engine.Tables;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The pivot engine's answer (the map {@code PivotCore.query} returns) as the engine's tidy tables. Only layout happens here: every figure is
 * the one the pivot engine finished, read from its cell, and a column of the schema that the answer does not hold is null.
 */
final class AnswerTables {

    /** How the Others member of a top N is written in every output (the pivot engine's own sentinel holds a NUL, which no text format keeps). */
    static final String OTHERS_TEXT = "(others)";

    private AnswerTables() {}

    /** The canonical key, or a member, with the pivot engine's Others sentinel written {@link #OTHERS_TEXT}; null is null. */
    static String shown(String canonical) {
        return canonical == null ? null : canonical.replace(CellKey.OTHERS, OTHERS_TEXT);
    }

    private static Object shown(Object canonical) {
        return canonical instanceof String s ? shown(s) : canonical;
    }

    /** One row per cell and value: coordinates, label, figure, text, rows and the note that says why a figure is empty. */
    @SuppressWarnings("unchecked")
    static Table cells(TableSchema schema, Map<String, Object> answer) {
        Tables.Builder t = Tables.of(schema);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) answer.get("rows");
        List<Map<String, Object>> cols = (List<Map<String, Object>>) answer.get("columns");
        Map<String, Map<String, Object>> cells = (Map<String, Map<String, Object>>) answer.get("cells");
        List<Map<String, Object>> measures = (List<Map<String, Object>>) answer.get("measures");
        for (Map<String, Object> r : rows) {
            if ("header".equals(r.get("kind"))) {
                continue;                                               // a header shares its total's cells
            }
            for (Map<String, Object> c : cols) {
                Map<String, Object> cell = cells.get(r.get("key") + "|" + c.get("key"));
                if (cell == null) {
                    continue;
                }
                Map<String, Object> values = (Map<String, Object>) cell.get("values");
                Map<String, String> notes = (Map<String, String>) cell.getOrDefault("notes", Map.of());
                long members = cell.get("members") instanceof Number n ? n.longValue() : 0;
                for (Map<String, Object> m : measures) {
                    String label = String.valueOf(m.get("label"));
                    Object v = values.get(label);
                    t.row(shown(r.get("key")), shown(c.get("key")), label, v instanceof Number n ? (Object) n.doubleValue() : null,
                            v == null || v instanceof Number ? null : String.valueOf(v), members, notes.get(label));
                }
            }
        }
        return t.build();
    }

    /** One row per node of each axis, in the order the axis shows them (a node once: its header, not its subtotal line). */
    @SuppressWarnings("unchecked")
    static Table members(TableSchema schema, Map<String, Object> answer) {
        Tables.Builder t = Tables.of(schema);
        for (String axis : List.of("rows", "columns")) {
            long ordinal = 0;
            for (Map<String, Object> n : (List<Map<String, Object>>) answer.get(axis)) {
                if ("total".equals(n.get("kind"))) {
                    continue;                                            // the subtotal line of a node already given as its header
                }
                List<List<String>> path = (List<List<String>>) n.get("path");
                String parent = path.isEmpty() ? null : CellKey.of(coords(path.subList(0, path.size() - 1))).canonical();
                t.row(axis, shown(n.get("key")), ((Number) n.get("depth")).longValue(), n.get("dim"), shown(n.get("value")), shown(parent),
                        Boolean.TRUE.equals(n.get("expanded")), "others".equals(n.get("kind")), ordinal++);
            }
        }
        return t.build();
    }

    private static SortedMap<String, String> coords(List<List<String>> path) {
        SortedMap<String, String> m = new TreeMap<>();
        path.forEach(p -> m.put(p.get(0), p.get(1)));
        return m;
    }

    /** The coordinates of a canonical key ({@code DESK=FX|month=2026-10}; {@code *} is none; the member {@code (others)} is the Others member). */
    static SortedMap<String, String> read(String canonical) {
        SortedMap<String, String> m = new TreeMap<>();
        for (String part : canonical == null ? new String[0] : canonical.split("\\|")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                String member = part.substring(eq + 1);
                m.put(part.substring(0, eq), OTHERS_TEXT.equals(member) ? CellKey.OTHERS : member);
            }
        }
        return m;
    }

    /**
     * {@code changes} from the answers of the split view here and at the other date: per cell and member of the split, before, after and the
     * change (a side that has no figure is null; the change then reads it as 0).
     */
    static Table changes(TableSchema schema, String split, Table here, Table there) {
        Map<String, Double[]> rows = new TreeMap<>();
        for (int side = 0; side < 2; side++) {
            Table t = side == 0 ? there : here;
            if (t == null) {
                continue;
            }
            for (int i = 0; i < t.rows(); i++) {
                SortedMap<String, String> col = read(t.texts("COLUMN")[i]);
                String by = col.remove(split);
                String k = t.texts("ROW")[i] + "\u0000" + (col.isEmpty() ? "*" : shown(CellKey.of(col).canonical())) + "\u0000" + t.texts("VALUE")[i] + "\u0000"
                        + (by == null ? "*" : shown(by));
                Double[] ba = rows.computeIfAbsent(k, x -> new Double[2]);
                ba[side] = t.isNull("NUMBER", i) ? null : t.numbers("NUMBER")[i];
            }
        }
        Tables.Builder out = Tables.of(schema);
        rows.forEach((k, ba) -> {
            String[] p = k.split("\u0000", -1);
            Double change = ba[0] == null && ba[1] == null ? null : (ba[1] == null ? 0 : ba[1]) - (ba[0] == null ? 0 : ba[0]);
            out.row(shown(p[0]), shown(p[1]), p[2], shown(p[3]), ba[0], ba[1], change);
        });
        return out.build();
    }

    /** The member rows of one cell: one line per value, the row's place in the cell, its column and its text. */
    static Table rows(TableSchema schema, List<String> columns, List<List<Object>> rows, long first) {
        Tables.Builder t = Tables.of(schema);
        List<Object[]> lines = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            for (int c = 0; c < columns.size(); c++) {
                Object v = rows.get(i).get(c);
                lines.add(new Object[] {first + i, columns.get(c), v == null ? null : v instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15
                        ? Long.toString((long) (double) d) : String.valueOf(v)});
            }
        }
        for (Object[] line : lines) {
            t.row(line);
        }
        return t.build();
    }
}
