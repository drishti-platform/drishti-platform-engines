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

import com.ash.drishtiplatform.api.engine.Cell;
import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.api.engine.Tables;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Name;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The workbook of the analytics engine: deterministic, values only on Data, named figures that a spreadsheet recomputes. */
@Tag("kernel")
class AnalyticsBookTest {

    private static final Descriptor D = new AnalyticsEngine().descriptor();

    private static List<Double> members(int n) {
        Random r = new Random(11);
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(Math.round((r.nextGaussian() * 5e4) * 100) / 100.0);
        }
        return out;
    }

    /** A cells table of three rows: the grand total (a figure of the given value), an Others member and a cell with no figure. */
    private static Table cells(double figure) {
        Tables.Builder t = Tables.of(D.schema("cells"));
        t.row("*", "*", "F", figure, null, 50L, null);
        t.row("REGION=(others)", "*", "F", 1.5, null, 3L, null);
        t.row("REGION=EMEA", "*", "F", null, null, 0L, "no values in the cell");
        return t.build();
    }

    private static byte[] write(Table cells, Table changes, AnalyticsBook.Named named) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AnalyticsBook.write(out, cells, changes, named);
        return out.toByteArray();
    }

    private static org.apache.poi.ss.usermodel.Cell cellOf(XSSFWorkbook wb, String name) {
        Name n = wb.getName(name);
        assertThat(n).as("defined name " + name).isNotNull();
        CellReference ref = new AreaReference(n.getRefersToFormula(), wb.getSpreadsheetVersion()).getFirstCell();
        assertThat(ref.getSheetName()).isEqualTo("Main");
        assertThat(ref.getCol()).as(name + " is in column B").isEqualTo((short) 1);
        Row row = wb.getSheet("Main").getRow(ref.getRow());
        return row.getCell(ref.getCol());
    }

    private static double reference(List<Double> v, String fn) {
        double sum = 0;
        double c = 0;
        for (double x : v) {                                           // compensated: the engine's own way of adding
            double y = x - c;
            double t = sum + y;
            c = (t - sum) - y;
            sum = t;
        }
        return switch (fn) {
            case "sum" -> sum;
            case "avg" -> sum / v.size();
            case "min" -> v.stream().mapToDouble(d -> d).min().orElseThrow();
            case "max" -> v.stream().mapToDouble(d -> d).max().orElseThrow();
            default -> v.size();
        };
    }

    @Test
    void twoWritesGiveTheSameBytesAndDataHoldsNoFormula() throws Exception {
        List<Double> m = members(50);
        AnalyticsBook.Named named = new AnalyticsBook.Named(0, "sum", "PNL", m);
        byte[] a = write(cells(reference(m, "sum")), null, named);
        assertThat(write(cells(reference(m, "sum")), null, named)).isEqualTo(a);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(a))) {
            for (Row row : wb.getSheet("Data")) {
                for (org.apache.poi.ss.usermodel.Cell c : row) {
                    assertThat(c.getCellType()).as("Data " + c.getAddress()).isNotEqualTo(CellType.FORMULA);
                }
            }
            assertThat(wb.getSheet("Main")).isNotNull();
        }
    }

    @Test
    void aSpreadsheetRecomputesEveryPlainFunctionFromTheMemberValues() throws Exception {
        List<Double> m = members(50);
        for (String fn : List.of("sum", "avg", "min", "max", "count")) {
            double want = reference(m, fn);
            byte[] bytes = write(cells(want), null, new AnalyticsBook.Named(0, fn, "PNL", m));
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
                org.apache.poi.ss.usermodel.Cell c = cellOf(wb, Cell.outName("cells", "NUMBER"));
                assertThat(c.getCellType()).isEqualTo(CellType.FORMULA);
                double recalculated = ev.evaluate(c).getNumberValue();
                assertThat(recalculated).as(fn).isCloseTo(want, org.assertj.core.data.Percentage.withPercentage(1e-9 * 100));
                assertThat(c.getNumericCellValue()).as(fn + " cached").isCloseTo(recalculated, org.assertj.core.data.Percentage.withPercentage(1e-12 * 100));
                assertThat(cellOf(wb, "KEY_CELLS_ROW").getStringCellValue()).isEqualTo("*");
                assertThat(cellOf(wb, "KEY_CELLS_COLUMN").getStringCellValue()).isEqualTo("*");
                assertThat(cellOf(wb, "KEY_CELLS_VALUE").getStringCellValue()).isEqualTo("F");
            }
        }
    }

    @Test
    void countOfTheRowsCountsTheirOrdinals() throws Exception {
        List<Double> ordinals = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            ordinals.add((double) i);
        }
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(write(cells(50), null, new AnalyticsBook.Named(0, "count", null, ordinals))))) {
            FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
            assertThat(ev.evaluate(cellOf(wb, "OUT_CELLS_NUMBER")).getNumberValue()).isEqualTo(50.0);
        }
    }

    @Test
    void aFigureThatIsNotPlainIsAReferenceToTheEnginesFigureInData() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(write(cells(123.456), null, new AnalyticsBook.Named(0, null, null, null))))) {
            org.apache.poi.ss.usermodel.Cell c = cellOf(wb, "OUT_CELLS_NUMBER");
            assertThat(c.getCellFormula()).isEqualTo("Data!$D$2");
            assertThat(wb.getCreationHelper().createFormulaEvaluator().evaluate(c).getNumberValue()).isEqualTo(123.456);
            assertThat(AnalyticsBook.dataCell(0)).isEqualTo("Data!$D$2");
        }
    }

    @Test
    void theNamedRowIsTheFirstPlainOneWithAFigureWithinTheBound() {
        Table t = cells(7);
        assertThat(AnalyticsBook.named(t, Set.of("F"), 100)).isEqualTo(0);
        assertThat(AnalyticsBook.named(t, Set.of("F"), 10)).as("the first row has more rows than the bound: the next plain one").isEqualTo(1);
        assertThat(AnalyticsBook.named(t, Set.of(), 100)).as("none plain: the first with a figure").isEqualTo(0);
        Tables.Builder none = Tables.of(D.schema("cells"));
        none.row("*", "*", "F", null, null, 0L, "no values in the cell");
        assertThat(AnalyticsBook.named(none.build(), Set.of("F"), 100)).isEqualTo(-1);
    }

    @Test
    void theChangesTableGivesSevenNamesAndATableWithoutFiguresStillSaysWhichRow() throws Exception {
        Tables.Builder c = Tables.of(D.schema("changes"));
        c.row("*", "*", "F", "DESK=FX", null, 5.0, 5.0);            // a side with no figure: the change reads it as 0
        c.row("*", "*", "F", "DESK=RATES", 2.0, 3.5, 1.5);
        Table changes = c.build();
        assertThat(AnalyticsBook.namedChange(changes)).as("the first with all three figures").isEqualTo(1);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(write(null, changes, null)))) {
            FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
            for (String k : List.of("ROW", "COLUMN", "VALUE", "BY")) {
                assertThat(cellOf(wb, Cell.keyName("changes", k)).getStringCellValue()).isNotNull();
            }
            assertThat(cellOf(wb, "KEY_CHANGES_BY").getStringCellValue()).isEqualTo("DESK=RATES");
            assertThat(ev.evaluate(cellOf(wb, "OUT_CHANGES_BEFORE")).getNumberValue()).isEqualTo(2.0);
            assertThat(ev.evaluate(cellOf(wb, "OUT_CHANGES_AFTER")).getNumberValue()).isEqualTo(3.5);
            assertThat(ev.evaluate(cellOf(wb, "OUT_CHANGES_CHANGE")).getNumberValue()).isEqualTo(1.5);
        }
        Tables.Builder one = Tables.of(D.schema("changes"));
        one.row("*", "*", "F", "DESK=FX", null, 5.0, 5.0);
        assertThat(AnalyticsBook.namedChange(one.build())).isEqualTo(0);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(write(null, one.build(), null)))) {
            FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
            assertThat(wb.getName("OUT_CHANGES_BEFORE")).as("a name only for a figure the named row has").isNull();
            assertThat(ev.evaluate(cellOf(wb, "OUT_CHANGES_CHANGE")).getNumberValue()).as("a blank side reads as 0").isEqualTo(5.0);
        }
    }

    @Test
    void theOthersMemberAndEveryTextAreValidXml() throws Exception {
        byte[] bytes = write(cells(1.0), null, null);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(wb.getSheet("Data").getRow(2).getCell(0).getStringCellValue()).isEqualTo("REGION=(others)");
            assertThat(cellOf(wb, "KEY_CELLS_ROW").getStringCellValue()).as("with nothing named, the first row says which row the names are").isEqualTo("*");
        }
    }
}
