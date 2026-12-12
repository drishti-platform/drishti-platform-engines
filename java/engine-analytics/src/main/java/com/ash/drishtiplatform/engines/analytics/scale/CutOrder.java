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

import java.util.Comparator;
import java.util.List;

/**
 * The fixed row order of a cut. When a query gives no order, rows leave a cut (a drill page, a capped read) in this one: every column
 * left to right, numbers by value, text by text, nulls last. Repeated asks, paged asks and side-by-side compares then see the same rows.
 */
public final class CutOrder {

    /** The order in words, as an answer states it. */
    public static final String WORDS = "all columns left to right, nulls last";
    /** The same order as SQL for DuckDB. */
    public static final String SQL = "ORDER BY ALL NULLS LAST";

    private static final Comparator<List<Object>> ROWS = CutOrder::compare;

    private CutOrder() {}

    /** The comparator of rows (lists of cells). */
    public static Comparator<List<Object>> rows() {
        return ROWS;
    }

    /** Two rows by every column left to right. */
    public static int compare(List<Object> a, List<Object> b) {
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            int c = cell(a.get(i), b.get(i));
            if (c != 0) {
                return c;
            }
        }
        return Integer.compare(a.size(), b.size());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int cell(Object x, Object y) {
        if (x == null || y == null) {
            return x == y ? 0 : x == null ? 1 : -1;
        }
        if (x instanceof Number p && y instanceof Number q) {
            return Double.compare(p.doubleValue(), q.doubleValue());
        }
        if (x.getClass() == y.getClass() && x instanceof Comparable c) {
            return c.compareTo(y);
        }
        return String.valueOf(x).compareTo(String.valueOf(y));
    }
}
