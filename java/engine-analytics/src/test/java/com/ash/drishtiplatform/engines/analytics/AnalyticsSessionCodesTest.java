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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.api.engine.Cell;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.Explaining;
import com.ash.drishtiplatform.api.engine.Request;
import com.ash.drishtiplatform.api.engine.tck.Cases;
import com.ash.drishtiplatform.api.engine.tck.KitHost;
import com.ash.drishtiplatform.api.engine.tck.RachanaEl;
import com.ash.drishtiplatform.api.error.DrishtiException;
import com.ash.drishtiplatform.api.error.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The codes the engine raises that a case cannot expect: the refusals of explain and workbook, and a masked figure. */
@Tag("kernel")
class AnalyticsSessionCodesTest {

    private static final String YAML = """
            suite: unit/codes
            engine: analytics
            since: "0.1"
            description: the table of the codes test
            given:
              snapshot: { date: "2026-10-30" }
              inputs:
                tables:
                  tables:
                    trades:
                      rows: [ { REGION: "EMEA", PNL: 10.5 }, { REGION: "EMEA", PNL: 4.0 }, { REGION: "APAC", PNL: 2.25 }, { REGION: "AMER", PNL: 1.0 } ]
            cases:
              - id: pivot
                source: "unit"
                request: { outputs: [ cells ], params: { view: { source: trades, rows: [ REGION ], values: [ { measure: "sum(PNL)", as: P } ] } }, visibility: all, seed: 0 }
                expect: { status: complete }
            """;

    private interface Use {
        void with(Explaining session, Request request) throws Exception;
    }

    private static void open(Map<String, Object> options, Use use) throws Exception {
        Path work = Files.createTempDirectory("analytics-codes-");
        try {
            KitHost host = new KitHost(KitHost.of(AnalyticsEngine.class), work, new RachanaEl());
            Cases.Case c = Cases.parse(YAML, Path.of("codes.yaml")).get(0);
            KitHost.Variation v = KitHost.Variation.PLAIN.options(options);
            try (KitHost.Opened o = host.open(c, v)) {
                use.with((Explaining) o.session(), KitHost.request(host.descriptor(), c, v));
            }
        } finally {
            try (Stream<Path> s = Files.walk(work)) {
                s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
                // the work folder is a temp folder
            }
        }
    }

    private static Cell cell(String row, String column, String value, String output, String col) {
        return new Cell(output, col, new TreeMap<>(Map.of("ROW", row, "COLUMN", column, "VALUE", value)));
    }

    @Test
    void anExplanationOfAnythingButAFigureOfTheAnswerIsENG3005() throws Exception {
        open(Map.of(), (s, r) -> {
            assertThatThrownBy(() -> s.explain(r, cell("*", "*", "P", "cells", "TEXT"), null)).isInstanceOfSatisfying(EngineException.class,
                    e -> assertThat(e.code()).isEqualTo("ENG-3005"));
            assertThatThrownBy(() -> s.explain(r, cell("REGION=NOWHERE", "*", "P", "cells", "NUMBER"), null)).isInstanceOfSatisfying(EngineException.class, e -> {
                assertThat(e.code()).isEqualTo("ENG-3005");
                assertThat(e.kind()).isEqualTo(Kind.REFUSED);
            });
        });
    }

    @Test
    void aWorkbookOverTheLimitIsENG5004NamingTheOption() throws Exception {
        open(Map.of("workbook-rows", 2), (s, r) -> assertThatThrownBy(() -> s.workbook(r, new ByteArrayOutputStream(), null))
                .isInstanceOfSatisfying(EngineException.class, e -> {
                    assertThat(e.code()).isEqualTo("ENG-5004");
                    assertThat(e.kind()).isEqualTo(Kind.LIMIT);
                    assertThat(e.getMessage()).contains("workbook-rows");
                }));
    }

    @Test
    void aMaskedFigureIsENG4003IfThePivotEngineEverReportsOne() {
        for (ErrorCode code : new ErrorCode[] {ErrorCode.FORBIDDEN, ErrorCode.PIVOT_MASKED}) {
            EngineException e = AnalyticsSession.refused(new DrishtiException(code, "SALARY is masked"), null);
            assertThat(e.code()).isEqualTo("ENG-4003");
            assertThat(e.kind()).isEqualTo(Kind.NOT_PERMITTED);
        }
    }

    @Test
    void refusalsAreChosenByTheirKindNeverTheirWords() {
        assertThat(AnalyticsSession.refused(PivotView.bad("two values are called 'x': name one with \"as\""), null).code()).isEqualTo("QRY-1003");
        assertThat(AnalyticsSession.refused(PivotView.bad("two values are called 'x'"), Map.of("values", java.util.List.of("sum(PNL)", "sum(PNL)"))).code())
                .isEqualTo("QRY-1005");
        assertThat(AnalyticsSession.refused(PivotView.bad("unknown function frobnicate"), null).code()).isEqualTo("QRY-1003");
    }
}
