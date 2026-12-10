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

import com.ash.drishtiplatform.api.analytics.preview.PivotProvider;
import com.ash.drishtiplatform.api.engine.Batch;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.Filter;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.Scan;
import com.ash.drishtiplatform.engines.analytics.rows.RowsProvider;
import java.util.ArrayList;
import java.util.List;

/**
 * The rows of one input table, as the caller may read them (the host applied the row rules and masks before delivery), made into the
 * pivot engine's {@link RowsProvider}. A column is a number column when every value of it reads back as the number it came from (its text
 * is that number's own text: a code such as 007 stays text), and text otherwise, so the dimensions of both read as the host's group keys do.
 */
final class TableRows {

    private TableRows() {}

    /** The provider over the table's rows, or an {@code ENG}-free refusal: {@code QRY-2003} when the table holds more than {@code maxRows}. */
    static RowsProvider read(String source, InputTable table, Filter where, int batchRows, long maxRows) throws EngineException {
        List<String> names = table.columns().stream().sorted().toList();
        long known = table.rows();
        if (known > maxRows) {
            throw tooMany(source, known, maxRows);
        }
        List<Object[]> rows = new ArrayList<>();
        boolean[] number = new boolean[names.size()];
        java.util.Arrays.fill(number, true);
        table.scan(new Scan(names, where, batchRows), (Batch b) -> {
            int n = b.rows();
            if (rows.size() + (long) n > maxRows) {
                throw tooMany(source, rows.size() + (long) n, maxRows);
            }
            String[][] texts = new String[names.size()][];
            double[][] numbers = new double[names.size()][];
            for (int c = 0; c < texts.length; c++) {
                texts[c] = b.texts(names.get(c));
                numbers[c] = b.numbers(names.get(c));
            }
            for (int r = 0; r < n; r++) {
                Object[] row = new Object[texts.length];
                for (int c = 0; c < row.length; c++) {
                    String t = texts[c][r];
                    row[c] = t;
                    if (t != null && number[c] && !t.equals(text(numbers[c][r]))) {
                        number[c] = false;
                    }
                }
                rows.add(row);
            }
        });
        List<PivotProvider.Field> fields = new ArrayList<>();
        for (int c = 0; c < names.size(); c++) {
            fields.add(new PivotProvider.Field(names.get(c), number[c] ? "number" : "string", names.get(c), ""));
            if (number[c]) {
                for (Object[] row : rows) {
                    row[c] = row[c] == null ? null : Double.valueOf((String) row[c]);
                }
            }
        }
        return new RowsProvider(source, source, fields, rows);
    }

    /** A number as the host writes it as text: a whole number without a decimal point. */
    private static String text(double d) {
        if (Double.isNaN(d)) {
            return null;
        }
        return d == Math.rint(d) && Math.abs(d) < 9.007199254740992E15 ? Long.toString((long) d) : Double.toString(d);
    }

    private static EngineException tooMany(String source, long rows, long max) {
        return new EngineException("QRY-2003", Kind.LIMIT, source + " has " + rows + " rows, more than one request reads (" + max
                + ", the option max-rows): filter it at the source or raise the option; a table is never read in part");
    }
}
