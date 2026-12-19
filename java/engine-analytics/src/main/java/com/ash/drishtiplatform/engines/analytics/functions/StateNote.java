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

/**
 * A function that can say, from a cell's state, why its figure is empty when the reason is in the data (a parent that carries two values),
 * in words that replace the generic note "no values in the cell".
 */
public interface StateNote {

    /** The words for a state whose figure is empty because of the data, or null when the state has nothing to say. */
    String note(Object state);
}
