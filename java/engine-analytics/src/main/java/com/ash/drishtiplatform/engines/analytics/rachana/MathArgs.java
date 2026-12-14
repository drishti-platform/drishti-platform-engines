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
package com.ash.drishtiplatform.engines.analytics.rachana;

import com.ash.drishtiplatform.rachana.api.Node;
import com.ash.drishtiplatform.rachana.el.Values;
import java.util.ArrayList;
import java.util.List;

/**
 * The one place where the elements of a Rachana list become doubles for {@link MathFunctions}. Rules: a null or missing element is skipped (a
 * single list) or drops its pair (paired lists); a masked element anywhere makes the result masked ({@link #MASKED}); an element that is not a
 * number is an error naming the function, the argument and the element.
 */
final class MathArgs {
    /** The marker for "the result is masked". */
    static final Object MASKED = new Object();

    private MathArgs() {}

    /** The numbers of list argument {@code arg} (1-based in words), nulls skipped; null when the argument is empty; {@link #MASKED} when an element is masked. */
    static Object numbers(String fn, int arg, Object value) {
        Object s = Values.simplify(value);
        if (s == null) {
            return null;
        }
        if (!(s instanceof Node list && list.isArray())) {
            throw OnceAggregates.error(fn, "argument " + arg + " is not a list");
        }
        List<Double> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            Object e = element(fn, arg, i, list.get(i));
            if (e == MASKED) {
                return MASKED;
            }
            if (e != null) {
                out.add((Double) e);
            }
        }
        return out.isEmpty() ? null : out.stream().mapToDouble(Double::doubleValue).toArray();
    }

    /** Two lists of paired data: the pairs where both are present, as {@code double[][]{xs, ys}}; null when empty; {@link #MASKED} when a value is masked. Different lengths are refused. */
    static Object pairs(String fn, Object xs, Object ys) {
        Object a = Values.simplify(xs);
        Object b = Values.simplify(ys);
        if (a == null || b == null) {
            return null;
        }
        if (!(a instanceof Node x && x.isArray())) {
            throw OnceAggregates.error(fn, "argument 1 is not a list");
        }
        if (!(b instanceof Node y && y.isArray())) {
            throw OnceAggregates.error(fn, "argument 2 is not a list");
        }
        if (x.size() != y.size()) {
            throw OnceAggregates.error(fn, "the lists differ in length (" + x.size() + " and " + y.size() + ")");
        }
        List<Double> p = new ArrayList<>();
        List<Double> q = new ArrayList<>();
        for (int i = 0; i < x.size(); i++) {
            Object u = element(fn, 1, i, x.get(i));
            Object v = element(fn, 2, i, y.get(i));
            if (u == MASKED || v == MASKED) {
                return MASKED;
            }
            if (u != null && v != null) {
                p.add((Double) u);
                q.add((Double) v);
            }
        }
        return p.isEmpty() ? null : new double[][] {p.stream().mapToDouble(Double::doubleValue).toArray(), q.stream().mapToDouble(Double::doubleValue).toArray()};
    }

    /** One element: a Double, null for a null or missing one, {@link #MASKED} for a masked one; an error for anything else. */
    private static Object element(String fn, int arg, int index, Node e) {
        if (e.isMasked()) {
            return MASKED;
        }
        Object s = Values.simplify(e);
        if (s == null) {
            return null;
        }
        double d = Values.number(s);
        if (Double.isNaN(d)) {
            throw OnceAggregates.error(fn, "element " + (index + 1) + " of argument " + arg + " is not a number");
        }
        return d;
    }

    /** A number argument (not a list): masked or null give {@link #MASKED} or null; a non-number is an error. */
    static Object scalar(String fn, int arg, Object value) {
        if (Values.masked(value)) {
            return MASKED;
        }
        Object s = Values.simplify(value);
        if (s == null) {
            return null;
        }
        double d = Values.number(s);
        if (Double.isNaN(d)) {
            throw OnceAggregates.error(fn, "argument " + arg + " is not a number");
        }
        return d;
    }
}
