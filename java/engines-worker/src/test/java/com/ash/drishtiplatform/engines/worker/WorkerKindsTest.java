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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The one table of worker kinds: a descriptor's worker value is read here, and what is not a kind is refused in words that name the key. */
class WorkerKindsTest {

    @Test
    void aPythonWorkerIsKindAndEntry() {
        WorkerKinds.Entry e = WorkerKinds.resolve("python:tests_engine:Echo");
        assertThat(e.kind()).isSameAs(WorkerKinds.PYTHON);
        assertThat(e.entry()).isEqualTo("tests_engine:Echo");
    }

    @Test
    void anUnknownKindIsRefusedInWordsWithTheKey() {
        assertThatThrownBy(() -> WorkerKinds.resolve("rust:x:Y")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("worker:").hasMessageContaining("'rust'").hasMessageContaining("worker kinds: python");
    }

    @Test
    void aValueWithoutAnEntryOrWithNoValueIsRefusedInWords() {
        assertThatThrownBy(() -> WorkerKinds.resolve("python")).hasMessageContaining("<kind>:<module>:<Class>");
        assertThatThrownBy(() -> WorkerKinds.resolve("python:justamodule")).hasMessageContaining("<module>:<Class>");
        assertThatThrownBy(() -> WorkerKinds.resolve(" ")).hasMessageContaining("names no worker");
        assertThatThrownBy(() -> WorkerKinds.resolve(null)).hasMessageContaining("names no worker");
    }

    @Test
    void theKindsRowDrivesThePoolsSentences() {
        assertThat(WorkerKinds.of("python").strictPool()).isEqualTo("python");
        assertThat(WorkerKinds.PYTHON.interpreterWords()).contains("Python interpreter");
    }
}
