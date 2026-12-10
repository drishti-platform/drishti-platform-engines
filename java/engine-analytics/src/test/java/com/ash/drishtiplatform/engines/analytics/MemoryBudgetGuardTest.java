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

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Guard (minimal-heap rule): the engine session holds the rows of an ask against the host's budget slice and reports them; it never
 * answers {@code memoryBytes()} with a constant 0 while rows are held, and no row is read without a reservation.
 */
@Tag("kernel")
class MemoryBudgetGuardTest {

    private static String source(String name) throws Exception {
        return Files.readString(Path.of("src/main/java/com/ash/drishtiplatform/engines/analytics", name));
    }

    @Test
    void sessionNeverReportsZeroWhileHoldingRows() throws Exception {
        String s = source("AnalyticsSession.java");
        int at = s.indexOf("public long memoryBytes()");
        assertThat(at).isPositive();
        String body = s.substring(at, s.indexOf('}', at));
        assertThat(body).doesNotContain("return 0").contains("held.get()");
    }

    @Test
    void rowsAreReservedBeforeTheyAreRead() throws Exception {
        assertThat(source("AnalyticsSession.java")).contains("context.memory().reserve(");
        String rows = source("TableRows.java");
        assertThat(rows.indexOf("hold.resize(bytes(known")).isPositive().isLessThan(rows.indexOf("table.scan("));
        assertThat(rows).contains("MemoryBudget.Reservation hold");
    }
}
