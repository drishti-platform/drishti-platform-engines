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

import com.ash.drishtiplatform.api.engine.Cell;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.tools.xlsx.Sheet;
import com.ash.drishtiplatform.tools.xlsx.Workbook;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The analytics workbook, a pure function of the answer's tables (no clock, actor, provenance id or wall time: the same request writes the same
 * bytes). {@code Data} holds values only: the cells table (columns A to G, one header row, so the cells row {@code i} is Data row
 * {@code i + 2}), the changes table beside it (I to O) and, when the named cell is a plain measure, the member values of that cell (Q).
 * {@code Main} holds one row a defined name: the key of the named row, as text, and its figures: a formula over the member values when the
 * named cell is a plain sum, count, average, minimum or maximum (a spreadsheet recomputes it), else a reference to the engine's figure in Data.
 */
final class AnalyticsBook {

    /** The cells table's columns on Data. */
    static final int CELLS_FIRST = 0;
    /** The changes table's first column on Data (I). */
    static final int CHANGES_FIRST = 8;
    /** The named cell's member values on Data (Q). */
    static final int MEMBERS_COLUMN = 16;
    private static final int DATA_FIRST_ROW = 2;

    private AnalyticsBook() {}

    /**
     * The cell whose figure the workbook recomputes.
     *
     * @param cellsRow the row of the cells table
     * @param function {@code sum}, {@code count}, {@code avg}, {@code min} or {@code max}; null when the figure is only referenced
     * @param field the field of the function; null for {@code count()}
     * @param members the cell's member values (for {@code count()}: the rows' ordinals); null when the figure is only referenced
     */
    record Named(int cellsRow, String function, String field, List<Double> members) {}

    /** The Data cell of the NUMBER of the cells table's row {@code cellsRow}, as a reference. */
    static String dataCell(int cellsRow) {
        return "Data!$D$" + (cellsRow + DATA_FIRST_ROW);
    }

    /** The Data cell of a figure of the changes table's row: {@code BEFORE}, {@code AFTER} or {@code CHANGE}. */
    static String changesCell(int row, String column) {
        char c = switch (column) {
            case "BEFORE" -> 'M';
            case "AFTER" -> 'N';
            case "CHANGE" -> 'O';
            default -> throw new IllegalArgumentException("no figure column " + column);
        };
        return "Data!$" + c + "$" + (row + DATA_FIRST_ROW);
    }

    /**
     * The row of the cells table the workbook names: the first with a figure, a plain label and at most {@code bound} rows; else the first
     * with a figure; else -1.
     */
    static int named(Table cells, Set<String> plainLabels, int bound) {
        int any = -1;
        for (int i = 0; i < cells.rows(); i++) {
            if (cells.isNull("NUMBER", i)) {
                continue;
            }
            any = any < 0 ? i : any;
            if (plainLabels.contains(cells.texts("VALUE")[i]) && cells.integers("ROWS")[i] <= bound) {
                return i;
            }
        }
        return any;
    }

    /** The changes row the workbook names: the first with all three figures, else the first with any, else the first row. */
    static int namedChange(Table changes) {
        int any = -1;
        for (int i = 0; i < changes.rows(); i++) {
            boolean b = !changes.isNull("BEFORE", i);
            boolean a = !changes.isNull("AFTER", i);
            boolean c = !changes.isNull("CHANGE", i);
            if (a && b && c) {
                return i;
            }
            any = any < 0 && (a || b || c) ? i : any;
        }
        return any >= 0 ? any : changes.rows() > 0 ? 0 : -1;
    }

    /** Writes the workbook; {@code cells} and {@code changes} may be null, and {@code named} too (nothing to recompute). */
    static void write(OutputStream out, Table cells, Table changes, Named named) throws IOException {
        int cellRows = cells == null ? 0 : cells.rows();
        int changeRows = changes == null ? 0 : changes.rows();
        int memberRows = named == null || named.members() == null ? 0 : named.members().size();
        try (Workbook wb = Workbook.to(out)) {
            Sheet data = wb.sheet("Data");
            data.row(1);
            if (cells != null) {
                header(data, CELLS_FIRST, "ROW", "COLUMN", "VALUE", "NUMBER", "TEXT", "ROWS", "NOTE");
            }
            if (changes != null) {
                header(data, CHANGES_FIRST, "ROW", "COLUMN", "VALUE", "BY", "BEFORE", "AFTER", "CHANGE");
            }
            if (memberRows > 0) {
                data.text(MEMBERS_COLUMN, named.field() == null ? "ROW" : named.field() + " of the named cell's rows", "header");
            }
            int lines = Math.max(cellRows, Math.max(changeRows, memberRows));
            for (int i = 0; i < lines; i++) {
                data.next();
                if (i < cellRows) {
                    data.text(0, cells.texts("ROW")[i], "normal").text(1, cells.texts("COLUMN")[i], "normal").text(2, cells.texts("VALUE")[i], "normal");
                    number(data, 3, cells, "NUMBER", i);
                    data.text(4, cells.isNull("TEXT", i) ? null : cells.texts("TEXT")[i], "normal").number(5, cells.integers("ROWS")[i], "int");
                    data.text(6, cells.isNull("NOTE", i) ? null : cells.texts("NOTE")[i], "normal");
                }
                if (i < changeRows) {
                    data.text(CHANGES_FIRST, changes.texts("ROW")[i], "normal").text(CHANGES_FIRST + 1, changes.texts("COLUMN")[i], "normal")
                            .text(CHANGES_FIRST + 2, changes.texts("VALUE")[i], "normal").text(CHANGES_FIRST + 3, changes.texts("BY")[i], "normal");
                    number(data, CHANGES_FIRST + 4, changes, "BEFORE", i);
                    number(data, CHANGES_FIRST + 5, changes, "AFTER", i);
                    number(data, CHANGES_FIRST + 6, changes, "CHANGE", i);
                }
                if (i < memberRows) {
                    data.number(MEMBERS_COLUMN, named.members().get(i), "decimal");
                }
            }
            Sheet main = wb.sheet("Main");
            main.row(1).text(0, "NAME", "header").text(1, "VALUE", "header");
            if (cellRows > 0) {
                int row = named == null ? 0 : named.cellsRow();
                key(wb, main, "cells", cells, row, List.of("ROW", "COLUMN", "VALUE"));
                if (named != null && !cells.isNull("NUMBER", row)) {
                    figure(wb, main, cells, named);
                }
            }
            if (changeRows > 0) {
                int row = namedChange(changes);
                key(wb, main, "changes", changes, row, List.of("ROW", "COLUMN", "VALUE", "BY"));
                for (String c : List.of("BEFORE", "AFTER", "CHANGE")) {
                    if (changes.isNull(c, row)) {
                        continue;                                           // a name only for a figure the named row has (8.3 rule 5)
                    }
                    String ref = changesCell(row, c);
                    double before = changes.isNull("BEFORE", row) ? 0 : changes.numbers("BEFORE")[row];
                    double after = changes.isNull("AFTER", row) ? 0 : changes.numbers("AFTER")[row];
                    String name = Cell.outName("changes", c);
                    main.next().text(0, name, "normal");
                    if ("CHANGE".equals(c)) {
                        main.formula(1, changesCell(row, "AFTER") + "-" + changesCell(row, "BEFORE"), after - before, "decimal");
                    } else {
                        main.formula(1, ref, changes.numbers(c)[row], "decimal");
                    }
                    wb.name(name, main.name(), "$B$" + main.rowNumber());
                }
            }
        }
    }

    private static void header(Sheet s, int first, String... names) {
        for (int i = 0; i < names.length; i++) {
            s.text(first + i, names[i], "header");
        }
    }

    private static void number(Sheet s, int col, Table t, String column, int row) {
        if (!t.isNull(column, row)) {
            s.number(col, t.numbers(column)[row], "decimal");
        }
    }

    /** The key names of the named row: its key columns as text cells of Main. */
    private static void key(Workbook wb, Sheet main, String output, Table t, int row, List<String> keys) {
        for (String k : keys) {
            String name = Cell.keyName(output, k);
            main.next().text(0, name, "normal").text(1, Cell.keyText(t.texts(k)[row]), "normal");
            wb.name(name, main.name(), "$B$" + main.rowNumber());
        }
    }

    /** OUT_CELLS_NUMBER: a formula over the member values of a plain cell, else a reference to the figure in Data. */
    private static void figure(Workbook wb, Sheet main, Table cells, Named named) {
        String name = Cell.outName("cells", "NUMBER");
        double engine = cells.numbers("NUMBER")[named.cellsRow()];
        main.next().text(0, name, "normal");
        List<Double> m = named.members();
        if (m != null && !m.isEmpty() && named.function() != null) {
            String range = "Data!$Q$2:$Q$" + (m.size() + 1);
            double sum = 0;
            double lo = Double.POSITIVE_INFINITY;
            double hi = Double.NEGATIVE_INFINITY;
            for (double v : m) {
                sum += v;                                                   // left to right, as a spreadsheet adds
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
            switch (named.function().toLowerCase(Locale.ROOT)) {
                case "sum" -> main.formula(1, "SUM(" + range + ")", sum, "decimal");
                case "avg" -> main.formula(1, "AVERAGE(" + range + ")", sum / m.size(), "decimal");
                case "min" -> main.formula(1, "MIN(" + range + ")", lo, "decimal");
                case "max" -> main.formula(1, "MAX(" + range + ")", hi, "decimal");
                default -> main.formula(1, "COUNT(" + range + ")", (double) m.size(), "decimal");
            }
        } else {
            main.formula(1, dataCell(named.cellsRow()), engine, "decimal");
        }
        wb.name(name, main.name(), "$B$" + main.rowNumber());
    }
}
