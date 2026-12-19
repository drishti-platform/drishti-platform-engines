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

import com.ash.drishtiplatform.api.error.DrishtiException;
import com.ash.drishtiplatform.api.error.ErrorCode;

/**
 * A view refused because of how a measure uses a function: the function is not known, or an aggregate is used where it cannot be. It is a
 * {@code PIVOT_BAD_VIEW} with exactly the words callers of the pivot engine always saw; {@link #why()} says which kind it is, so an engine
 * chooses its own code from the type and never from the words.
 */
public final class ViewRefusal extends DrishtiException {

    private static final long serialVersionUID = 1L;

    /** The kind of refusal. */
    public enum Why {
        /** a function the measure names does not exist (or is a function of model queries, not of a pivot value) */
        UNKNOWN_FUNCTION,
        /** an aggregate where it cannot be: inside another aggregate, or a row value or a non-aggregate where one is needed */
        AGGREGATE_MISUSE
    }

    private final transient Why why;

    public ViewRefusal(Why why, String words) {
        super(ErrorCode.PIVOT_BAD_VIEW, words);
        this.why = why;
    }

    public Why why() {
        return why;
    }
}
