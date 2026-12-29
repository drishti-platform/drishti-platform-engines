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

import static org.assertj.core.api.Assertions.assertThat;

import com.ash.drishtiplatform.api.engine.Finding;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A Python worker's {@code meta.findings} become the answer's data quality findings (engine API 0.1.12); a malformed one is left out with a note. */
class WorkerFindingsTest {

    @Test
    void wellFormedFindingsAreKept() {
        List<String> notes = new ArrayList<>();
        List<Finding> f = WorkerSession.findings(Map.of("findings", List.of(Map.of("kind", "netting-set", "date", "2026-12-24", "rule", "intake",
                "onFail", "warn", "checked", 120, "failing", "3", "words", "3 of 120 netting sets cannot be used", "sampleKeys", List.of("NS-1", "NS-2")))), notes);
        assertThat(f).singleElement().satisfies(x -> {
            assertThat(x.kind()).isEqualTo("netting-set");
            assertThat(x.checked()).isEqualTo(120);
            assertThat(x.failing()).isEqualTo(3);
            assertThat(x.sampleKeys()).containsExactly("NS-1", "NS-2");
        });
        assertThat(notes).isEmpty();
    }

    @Test
    void noFindingsIsNothingAndMalformedOnesAreSaid() {
        List<String> notes = new ArrayList<>();
        assertThat(WorkerSession.findings(Map.of(), notes)).isEmpty();
        assertThat(WorkerSession.findings(null, notes)).isEmpty();
        assertThat(notes).isEmpty();
        assertThat(WorkerSession.findings(Map.of("findings", "nope"), notes)).isEmpty();
        assertThat(WorkerSession.findings(Map.of("findings", List.of("x", Map.of("rule", "r"), Map.of("kind", "k", "rule", "r"))), notes)).hasSize(1);
        assertThat(notes).hasSize(2).anyMatch(n -> n.contains("not a list")).anyMatch(n -> n.contains("2 of the worker's findings"));
    }
}
