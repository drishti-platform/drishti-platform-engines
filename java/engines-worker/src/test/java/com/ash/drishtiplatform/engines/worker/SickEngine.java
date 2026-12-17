/*
 * Drishti Engines · first-party engines by contract.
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
package com.ash.drishtiplatform.engines.worker;

import com.ash.drishtiplatform.api.engine.Descriptors;

/** The same shell over an engine whose own health check says DEGRADED. */
public final class SickEngine extends WorkerEngine {

    public SickEngine() {
        super(Descriptors.of(SickEngine.class, "tests-sick"), SickEngine.class.getClassLoader(), "python:tests_engine.sick:Sick");
    }
}
