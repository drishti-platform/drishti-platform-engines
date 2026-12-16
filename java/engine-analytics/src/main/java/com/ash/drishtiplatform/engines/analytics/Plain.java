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

import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The values of a view that a spreadsheet can recompute from the member rows of a cell: a plain {@code sum}, {@code count}, {@code avg},
 * {@code min} or {@code max} of one field (or {@code count()} of the rows), with no show-as, in a view with no money conversion. Every other
 * measure (a formula, a holistic or once-per-parent measure, a share or a rank) is made by the pivot engine's own function.
 */
final class Plain {

    private static final Pattern SIMPLE = Pattern.compile("(?i)^(sum|count|avg|min|max)\\(\\s*([A-Za-z_][A-Za-z0-9_]*)?\\s*\\)$");

    private Plain() {}

    /** A plain value: {@code function} in lower case; {@code field} null for {@code count()}. */
    record Fn(String function, String field) {}

    /** The plain values of the view by their labels (none when the view converts money). */
    static Map<String, Fn> of(PivotView view) {
        Map<String, Fn> out = new LinkedHashMap<>();
        if (view.currency() != null) {
            return out;
        }
        for (PivotView.Value v : view.values()) {
            if (v.showAs() != null || v.measure() == null) {
                continue;
            }
            Matcher m = SIMPLE.matcher(v.measure().strip());
            if (!m.matches()) {
                continue;
            }
            String fn = m.group(1).toLowerCase(Locale.ROOT);
            String field = m.group(2);
            if (field == null && !"count".equals(fn)) {
                continue;                                               // only count may take no field
            }
            out.put(v.label(), new Fn(fn, field));
        }
        return out;
    }
}
