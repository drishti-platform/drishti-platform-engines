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
import com.ash.drishtiplatform.engines.python.PoolSettings;
import java.util.Map;

/** The generated line of Java every worker engine has: its descriptor (from its own JAR) and its loader. */
public final class TestsEngine extends WorkerEngine {

    public TestsEngine() {
        super(Descriptors.of(TestsEngine.class, "tests-engine"), TestsEngine.class.getClassLoader(), "python:tests_engine.echo:Echo");
    }

    /** The pools' settings, for the test that reads the options' effect. */
    public Map<String, PoolSettings> poolSettings() {
        return settings();
    }
}
