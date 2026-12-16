/*
 * Drishti Engines · the first-party platform engines.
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

import static org.assertj.core.api.Assertions.assertThat;

import com.ash.drishtiplatform.api.engine.tck.KitRun;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The kit on the engine as its host meets it: from the class path (the analytics engine is host-resident, so the kit's class mode, no JAR delivery group). */
class AnalyticsKitIT {

    /** Cases under tck/cases/analytics: 76 formula-parity cases + 13 hand cases (update when a case is added). */
    static final int CASES = 89;

    @Test
    void theEnginePassesTheKit() throws Exception {
        KitRun.Report r = KitRun.type(AnalyticsEngine.class, new KitRun.Settings(Path.of(System.getProperty("engine.cases")),
                Path.of(System.getProperty("engine.kit.out")), null, null));
        assertThat(r.engine()).isEqualTo("analytics");
        assertThat(r.cases()).isEqualTo(CASES); // a run that matches no case must fail, never pass
        assertThat(r.failures()).isEmpty();
        assertThat(r.lawsPassed()).contains("repeat", "threads", "batching", "order", "seed", "explain");
    }
}
