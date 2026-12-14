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

import com.ash.drishtiplatform.engines.analytics.rachana.EngineFunctions;
import com.ash.drishtiplatform.engines.analytics.rachana.MathFunctions;
import com.ash.drishtiplatform.rachana.el.FunctionProvider;
import com.ash.drishtiplatform.rachana.el.FunctionTable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The provider's names: Core's never, the pivot engine's never, no finance word, and neither Drishti Math's quant package nor Drishti Quant imported. */
class MathFunctionsNamesTest {
    private static final List<String> NAMES = new MathFunctions().functions().stream().map(FunctionProvider.Provided::name).toList();

    @Test
    void eighteenDistinctNames() {
        assertThat(NAMES).hasSize(18).doesNotHaveDuplicates();
    }

    @Test
    void noNameIsCoresAndNoneIsThePivotEngines() {
        FunctionTable core = FunctionTable.core();
        for (String n : NAMES) {
            assertThat(core.has(n)).as(n + " is a Core function").isFalse();
        }
        Set<String> engine = new java.util.HashSet<>();
        new EngineFunctions().functions().forEach(p -> engine.add(p.name()));
        assertThat(engine).doesNotContainAnyElementsOf(NAMES);
    }

    @Test
    void noNameAndNoDescriptionNamesARiskMeasure() {
        List<String> words = List.of("var", "es", "expected shortfall", "backtest", "kupiec", "christoffersen", "frtb", "simm", "pfe");
        for (FunctionProvider.Provided p : new MathFunctions().functions()) {
            String text = (p.name() + " " + p.description()).toLowerCase(java.util.Locale.ROOT);
            for (String w : words) {
                assertThat(java.util.regex.Pattern.compile("(?<![a-z_])" + java.util.regex.Pattern.quote(w) + "(?![a-z_])").matcher(text).find())
                        .as(p.name() + " names " + w).isFalse();
            }
        }
    }

    @Test
    void theSourcesImportNoQuantPackage() throws Exception {
        Path dir = Path.of("src/main/java/com/ash/drishtiplatform/engines/analytics/rachana");
        for (String f : List.of("MathFunctions.java", "MathArgs.java")) {
            assertThat(Files.readString(dir.resolve(f))).as(f).doesNotContain("math.quant").doesNotContain("drishtiplatform.quant");
        }
    }
}
