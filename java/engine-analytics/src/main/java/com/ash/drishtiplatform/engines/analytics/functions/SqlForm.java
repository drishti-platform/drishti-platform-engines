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

import com.ash.drishtiplatform.api.analytics.AggFunction;
import com.ash.drishtiplatform.api.analytics.Kind;
import com.ash.drishtiplatform.api.analytics.preview.SqlAggFunction;
import java.util.List;

/**
 * The SQL form of an aggregation function, read through the preview {@link SqlAggFunction}: a function that does not implement it has no
 * SQL form (empty state, not mergeable when holistic), as the frozen interface's defaults said before the split. One place for the
 * {@code instanceof} check, so every caller says the same thing in words.
 */
public final class SqlForm {

    private SqlForm() {}

    /** The SQL expressions that make the state of one grouping set; empty when the function has no SQL form. */
    public static List<String> state(AggFunction<?> f, List<String> inputs) {
        return f instanceof SqlAggFunction<?> s ? s.sqlState(inputs) : List.of();
    }

    /** True when the function has a SQL form. */
    public static boolean has(AggFunction<?> f) {
        return f instanceof SqlAggFunction<?>;
    }

    /** True when the state of the SQL form merges with another (false for a holistic figure; a function with no SQL form: unless holistic). */
    public static boolean mergeable(AggFunction<?> f) {
        return f instanceof SqlAggFunction<?> s ? s.sqlStateMergeable() : f.kind() != Kind.HOLISTIC;
    }

    /** The state from the values of {@link #state}'s expressions; {@link UnsupportedOperationException} in words for a function with none. */
    @SuppressWarnings("unchecked")
    public static <S> S fromSql(AggFunction<S> f, Object[] parts) {
        if (f instanceof SqlAggFunction<?> s) {
            return ((SqlAggFunction<S>) s).fromSql(parts);
        }
        throw new UnsupportedOperationException(f.name() + " has no SQL form: its rows are fed in batches");
    }
}
