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

import com.ash.drishtiplatform.api.analytics.preview.Dim;
import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.engines.analytics.formula.FormulaFunction;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * The fields of the table a view reads: its dimensions (a field of a date grain is the field), its filters, the field of its currency, the
 * dimensions its open nodes are broken down by, and the fields its measures read. A request whose table lacks one of them is answered
 * as the input being not found (naming the field), never as a refusal.
 */
final class ViewFields {

    private ViewFields() {}

    /** The field names the view reads, sorted. A measure that does not read as a formula names none here: it is refused later, in its own words. */
    static SortedSet<String> of(PivotView v) {
        SortedSet<String> out = new TreeSet<>();
        v.rows().forEach(d -> out.add(d.field()));
        v.columns().forEach(d -> out.add(d.field()));
        v.filters().keySet().forEach(k -> out.add(Dim.parse(k).field()));
        if (v.currency() != null && v.currency().field() != null && !v.currency().field().isBlank()) {
            out.add(v.currency().field());
        }
        for (PivotView.Expansion e : v.expanded()) {
            if (e.by() != null && !e.by().isBlank()) {
                out.add(Dim.parse(e.by()).field());
            }
            e.path().forEach(pair -> out.add(Dim.parse(pair.get(0)).field()));
        }
        for (PivotView.Value value : v.values()) {
            String m = value.measure();
            if (m == null || m.strip().startsWith("fn:")) {
                continue;                                           // a custom function names its own inputs
            }
            try {
                out.addAll(FormulaFunction.of(m).fields());
            } catch (RuntimeException notAFormula) {
                // refused later, with its own words and code
            }
        }
        return out;
    }
}
