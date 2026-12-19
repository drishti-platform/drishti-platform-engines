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

import com.ash.drishtiplatform.api.analytics.preview.PivotProvider;
import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.api.analytics.preview.Viewer;
import com.ash.drishtiplatform.api.engine.Answer;
import com.ash.drishtiplatform.api.engine.Answers;
import com.ash.drishtiplatform.api.engine.Cell;
import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.api.engine.EngineContext;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.EngineMeter;
import com.ash.drishtiplatform.api.engine.Explaining;
import com.ash.drishtiplatform.api.engine.Explanation;
import com.ash.drishtiplatform.api.engine.Filter;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.Inputs;
import com.ash.drishtiplatform.api.engine.MemoryBudget;
import com.ash.drishtiplatform.api.engine.Missing;
import com.ash.drishtiplatform.api.engine.Request;
import com.ash.drishtiplatform.api.engine.Session;
import com.ash.drishtiplatform.api.engine.Snapshot;
import com.ash.drishtiplatform.api.engine.Step;
import com.ash.drishtiplatform.api.engine.Steps;
import com.ash.drishtiplatform.api.engine.Table;
import com.ash.drishtiplatform.api.engine.TableSchema;
import com.ash.drishtiplatform.api.error.DrishtiException;
import com.ash.drishtiplatform.engines.analytics.cache.StateCache;
import com.ash.drishtiplatform.engines.analytics.core.PivotCore;
import com.ash.drishtiplatform.engines.analytics.formula.FormulaLowering;
import com.ash.drishtiplatform.engines.analytics.functions.ViewRefusal;
import com.ash.drishtiplatform.engines.analytics.rows.RowsProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;

/**
 * An analytics session: the open input's handle and nothing else. Every ask reads the table its view names, as the caller, makes the pivot
 * engine's {@link RowsProvider} over those rows, asks a {@link PivotCore} that holds no cache, and lays the answer out as tables; nothing
 * derived from one ask is kept for another, so two visibilities never meet (the laws {@code interleaving} and {@code isolation} hold by
 * construction).
 */
final class AnalyticsSession implements Session, Explaining {

    static final String INPUT = "tables";

    private final Descriptor descriptor;
    private final EngineContext context;
    private final EngineMeter meter;
    private final AnalyticsEngine.Settings settings;
    private final Snapshot snapshot;
    private final Inputs inputs;
    private final AtomicLong held = new AtomicLong();
    private volatile boolean closed;

    AnalyticsSession(Descriptor descriptor, EngineContext context, EngineMeter meter, AnalyticsEngine.Settings settings, Snapshot snapshot,
            Inputs inputs) {
        this.descriptor = descriptor;
        this.context = context;
        this.meter = meter;
        this.settings = settings;
        this.snapshot = snapshot;
        this.inputs = inputs;
        meter.sessionOpened();
    }

    @Override
    public Snapshot snapshot() {
        return snapshot;
    }

    @Override
    public long memoryBytes() {
        return held.get();                                           // the rows of the asks in flight; nothing is kept between asks
    }

    /** The host-budget hold of one ask's rows: reserved before they are read, released when the ask has its answer. */
    private final class Hold implements AutoCloseable {
        private final MemoryBudget.Reservation reservation;
        private long bytes;

        Hold(MemoryBudget.Reservation reservation, long bytes) {
            this.reservation = reservation;
            this.bytes = bytes;
            held.addAndGet(bytes);
        }

        /** Keeps the session's figure equal to the reservation; the host refuses (ENG-5002) before the figure moves. */
        void resize(long to) throws EngineException {
            reservation.resize(to);
            held.addAndGet(to - bytes);
            bytes = to;
        }

        @Override
        public void close() {
            held.addAndGet(-bytes);
            bytes = 0;
            reservation.close();
        }
    }

    /** A view read, its pivot engine, and the answer; or the input that is missing. */
    private record Asked(PivotCore core, PivotView view, Viewer viewer, Missing missing, Hold hold) implements AutoCloseable {
        @Override
        public void close() {
            if (hold != null) {
                hold.close();
            }
        }
    }

    @Override
    public Answer ask(Request request, Control control) throws EngineException {
        return meter.measure(() -> compute(request, control), 0, 0);
    }

    private Answer compute(Request request, Control control) throws EngineException {
        List<Table> tables = new ArrayList<>();
        List<Missing> missing = new ArrayList<>();
        Map<String, Object> answer = null;
        for (String output : request.outputs()) {
            control.check();
            switch (output) {
                case "cells", "members" -> {
                    if (answer == null) {
                        try (Asked a = asked(request, view(request.params()), request.outputs())) {
                            if (a.missing() != null) {
                                missing.add(a.missing());
                                continue;
                            }
                            answer = query(a);
                        }
                    }
                    tables.add("cells".equals(output) ? AnswerTables.cells(schema("cells"), answer) : AnswerTables.members(schema("members"), answer));
                }
                case "changes" -> {
                    Object c = changes(request, control);
                    if (c instanceof Missing m) {
                        missing.add(m);
                    } else {
                        tables.add((Table) c);
                    }
                }
                case "rows" -> {
                    Object r = memberRows(request);
                    if (r instanceof Missing m) {
                        missing.add(m);
                    } else {
                        tables.add((Table) r);
                    }
                }
                default -> throw new EngineException("ENG-3001", Kind.REFUSED, "the analytics engine has no output " + output);
            }
        }
        return Answers.of(context, this, request, tables, missing.stream().distinct().toList());
    }

    private TableSchema schema(String output) {
        return descriptor.schema(output);
    }

    /** The request's one view, with the snapshot's business date when the view names none. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> view(Map<String, Object> params) throws EngineException {
        Object v = params.get("view");
        if (!(v instanceof Map<?, ?>)) {
            throw new EngineException("QRY-1001", Kind.REFUSED, "a request gives a view: the pivot to answer");
        }
        Map<String, Object> m = new LinkedHashMap<>((Map<String, Object>) v);
        String date = snapshot.dimensions().get("date");
        if (date != null && m.get("date") == null) {
            m.put("date", date);
        }
        return m;
    }

    /** Reads the view, finds its table as the caller and builds the pivot engine over its rows; or says the table or a column is missing. */
    private Asked asked(Request request, Map<String, Object> spec, List<String> outputs) throws EngineException {
        PivotView view;
        try {
            view = PivotView.parse(spec);
        } catch (DrishtiException e) {
            throw refused(e, spec);
        } catch (RuntimeException e) {
            throw new EngineException(codeOf(e, spec), Kind.REFUSED, "the view does not read: " + e.getMessage());
        }
        if (view.source() == null || view.source().isBlank()) {
            throw new EngineException("QRY-1003", Kind.REFUSED, "the view names no source table");
        }
        InputTable t = inputs.table(INPUT, view.source());
        if (!t.present()) {
            return new Asked(null, view, null, new Missing(INPUT + ":" + view.source(), null, snapshot, List.of(), outputs), null);
        }
        SortedSet<String> absent = ViewFields.of(view);
        absent.removeAll(t.columns());
        if (!absent.isEmpty()) {
            return new Asked(null, view, null, new Missing(INPUT + ":" + view.source(), null, snapshot, List.copyOf(absent), outputs), null);
        }
        Filter f = request.visibility() == null ? null : request.visibility().rows().get(INPUT);
        Hold hold = new Hold(context.memory().reserve(TableRows.BASE_BYTES, "rows of " + view.source()), TableRows.BASE_BYTES);
        try {
            RowsProvider provider = TableRows.read(view.source(), t, f == null ? Filter.ALL : f, settings.batchRows(), settings.maxRows(), new MemoryBudget.Reservation() {
                @Override
                public void resize(long bytes) throws EngineException {
                    hold.resize(bytes);
                }

                @Override
                public void close() {}
            });
            PivotCore core = new PivotCore(List.of(provider), StateCache.none(), settings.pivot());
            return new Asked(core, view, Viewer.of(request.actor()), null, hold);
        } catch (EngineException | RuntimeException e) {
            hold.close();
            throw e;
        }
    }

    private Map<String, Object> query(Asked a) throws EngineException {
        try {
            return a.core().query(a.viewer(), a.view());
        } catch (DrishtiException e) {
            throw refused(e, null);
        } catch (IllegalArgumentException | FormulaLowering.FormulaException e) {
            throw new EngineException(codeOf(e, null), Kind.REFUSED, String.valueOf(e.getMessage()));
        }
    }

    /** The pivot engine's refusals in this engine's codes; {@code spec} is the request's view map (null once the view has read). */
    static EngineException refused(DrishtiException e, Map<String, Object> spec) {
        String w = e.getMessage();
        return switch (e.errorCode().name()) {
            case "PIVOT_TOO_MANY_CELLS" -> new EngineException(w.contains("holistic") ? "QRY-2002" : "QRY-2001", Kind.LIMIT, w);
            case "PIVOT_NOT_FOUND" -> new EngineException("QRY-4001", Kind.REFUSED, w);
            case "FORBIDDEN", "PIVOT_MASKED" -> new EngineException("ENG-4003", Kind.NOT_PERMITTED, w);
            default -> new EngineException(codeOf(e, spec), Kind.REFUSED, w);
        };
    }

    /**
     * The code of a refused view, chosen by what the refusal is and never by its words: a function that is not known, or an aggregate used
     * where it cannot be, is QRY-1004 (a {@link ViewRefusal}, or a formula refusal that says so, anywhere in the causes); two values of the
     * view with one label are QRY-1005 (read from the request's view); anything else is QRY-1003.
     */
    private static String codeOf(Throwable e, Map<String, Object> spec) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ViewRefusal || t instanceof FormulaLowering.FormulaException f && f.why() != null) {
                return "QRY-1004";
            }
        }
        return twoLabels(spec) ? "QRY-1005" : "QRY-1003";
    }

    /** Whether two values of the view map carry one label (a string is a measure with no {@code as}). */
    private static boolean twoLabels(Map<String, Object> spec) {
        if (spec == null || !(spec.get("values") instanceof List<?> values)) {
            return false;
        }
        Set<String> labels = new HashSet<>();
        for (Object o : values) {
            try {
                PivotView.Value v = o instanceof Map<?, ?> m ? new PivotView.Value(text(m.get("measure")), text(m.get("as")), text(m.get("showAs")))
                        : new PivotView.Value(String.valueOf(o), null, null);
                if (!labels.add(v.label())) {
                    return true;
                }
            } catch (RuntimeException unreadable) {
                return false;                                           // a value that does not read is refused for that, not for a repeat
            }
        }
        return false;
    }

    private static String text(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /**
     * Why the cells moved: the view with the split dimension added as its innermost column, answered here and at the other date (this
     * engine there, through {@code EngineContext.peer}, under the same visibility); each cell's change by member of the split.
     */
    @SuppressWarnings("unchecked")
    private Object changes(Request request, Control control) throws EngineException {
        Object against = request.param("against");
        Object split = request.param("split-by");
        if (!(request.param("view") instanceof Map<?, ?>) || against == null || split == null) {
            throw new EngineException("QRY-1001", Kind.REFUSED, "changes needs view, against and split-by");
        }
        Map<String, Object> v = view(request.params());
        List<Object> cols = new ArrayList<>(v.get("columns") instanceof List<?> l ? (List<Object>) l : List.of());
        if (cols.contains(split) || (v.get("rows") instanceof List<?> r && r.contains(split))) {
            throw new EngineException("QRY-1005", Kind.REFUSED, split + " is already on an axis of the view: split by another dimension");
        }
        cols.add(split);
        v.put("columns", cols);
        v.put("expandTo", Map.of("rows", v.get("expandTo") instanceof Map<?, ?> et && et.get("rows") instanceof Number n ? n : 1, "columns", cols.size()));
        SortedMap<String, Object> p = new TreeMap<>(Map.of("view", v));
        Table here;
        try (Asked a = asked(request, v, request.outputs())) {
            if (a.missing() != null) {
                return a.missing();
            }
            here = AnswerTables.cells(schema("cells"), query(a));
        }
        Map<String, String> dims = new TreeMap<>(snapshot.dimensions());
        dims.put("date", String.valueOf(against));
        var peer = context.peer(Snapshot.of(dims));
        if (peer.isEmpty()) {
            throw new EngineException("QRY-3004", Kind.UNAVAILABLE, "the host offers no answer at " + against + ": changes needs this engine asked at the other date");
        }
        Answer other = peer.get().ask("cells", p, request, control);
        return AnswerTables.changes(schema("changes"), String.valueOf(split), here, other.table("cells"));
    }

    /** The rows of the table that make one cell, as the caller may see them, from the offset, at most the limit. */
    private Object memberRows(Request request) throws EngineException {
        Object cell = request.param("cell");
        if (cell == null || String.valueOf(cell).isBlank()) {
            throw new EngineException("QRY-1001", Kind.REFUSED, "the rows output needs the cell whose rows it lists (param cell)");
        }
        SortedMap<String, String> coords = AnswerTables.read(String.valueOf(cell));
        int offset = request.param("offset") instanceof Number n ? n.intValue() : 0;
        int limit = request.param("limit") instanceof Number n ? n.intValue() : 1000;
        try (Asked a = asked(request, view(request.params()), request.outputs())) {
            if (a.missing() != null) {
                return a.missing();
            }
            Set<String> dims = new java.util.TreeSet<>();
            a.view().rows().forEach(d -> dims.add(d.id()));
            a.view().columns().forEach(d -> dims.add(d.id()));
            for (String dim : coords.keySet()) {
                if (!dims.contains(dim)) {
                    throw new EngineException("QRY-4001", Kind.REFUSED, "the cell " + cell + " is not in the view: its dimensions are " + dims);
                }
            }
            PivotProvider.Rows rows = a.core().drill(a.viewer(), a.view(), coords, offset, limit);
            if (offset == 0 && rows.rows().isEmpty()) {
                throw new EngineException("QRY-4001", Kind.REFUSED, "the cell " + cell + " is not in the view: no row of the table is in it");
            }
            return AnswerTables.rows(schema("rows"), rows.columns(), rows.rows(), offset);
        } catch (DrishtiException e) {
            throw new EngineException("QRY-4001", Kind.REFUSED, e.getMessage());
        }
    }

    /** The row of the cells table that a cell names ({@code ROW}, {@code COLUMN}, {@code VALUE}), or -1. */
    private static int rowOf(Table cells, Cell cell) {
        for (int i = 0; i < cells.rows(); i++) {
            if (cells.texts("ROW")[i].equals(cell.key().get("ROW")) && cells.texts("COLUMN")[i].equals(cell.key().get("COLUMN"))
                    && cells.texts("VALUE")[i].equals(cell.key().get("VALUE"))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The member values of one cell of a plain measure, as the caller may see them: the field's non-null numbers (for {@code count()}, the
     * rows' ordinals). Null when the cell has more rows than {@code workbook-rows}, is the Others member, or its field is not a number.
     */
    private List<Double> members(Asked a, Table cells, int row, Plain.Fn fn) {
        long rows = cells.integers("ROWS")[row];
        if (rows > settings.workbookRows()) {
            return null;
        }
        List<Double> out = new ArrayList<>();
        if (fn.field() == null) {
            for (long i = 0; i < rows; i++) {
                out.add((double) i);
            }
            return out;
        }
        SortedMap<String, String> coords = AnswerTables.read(cells.texts("ROW")[row]);
        coords.putAll(AnswerTables.read(cells.texts("COLUMN")[row]));
        try {
            for (int offset = 0; ; offset += PivotCore.DRILL_PAGE_MAX) {
                PivotProvider.Rows page = a.core().drill(a.viewer(), a.view(), coords, offset, PivotCore.DRILL_PAGE_MAX);
                int at = page.columns().indexOf(fn.field());
                if (at < 0) {
                    return null;
                }
                for (List<Object> r : page.rows()) {
                    Object v = r.get(at);
                    if (v instanceof Double d) {
                        out.add(d);
                    } else if (v != null) {
                        return null;                                    // a field of text: its figure is the engine's
                    }
                }
                if (page.rows().size() < PivotCore.DRILL_PAGE_MAX || out.size() > settings.workbookRows()) {
                    break;
                }
            }
        } catch (DrishtiException refused) {
            return null;                                                // an Others member, or a cell the view no longer holds
        }
        return out.size() > settings.workbookRows() ? null : out;
    }

    @Override
    public Explanation explain(Request request, Cell cell, Control control) throws EngineException {
        if ("changes".equals(cell.output()) && List.of("BEFORE", "AFTER", "CHANGE").contains(cell.column())) {
            return explainChange(request, cell, control);
        }
        if (!"cells".equals(cell.output()) || !"NUMBER".equals(cell.column()) || cell.key().get("VALUE") == null) {
            throw new EngineException("ENG-3005", Kind.REFUSED, "only NUMBER of cells, and BEFORE, AFTER and CHANGE of changes, are explained here");
        }
        try (Asked a = asked(request, view(request.params()), List.of("cells"))) {
            if (a.missing() != null) {
                throw new EngineException("ENG-3005", Kind.REFUSED, a.missing().words());
            }
            Table cells = AnswerTables.cells(schema("cells"), query(a));
            int row = rowOf(cells, cell);
            if (row < 0 || cells.isNull("NUMBER", row)) {
                throw new EngineException("ENG-3005", Kind.REFUSED, "the cell " + cell.key() + " is not a figure of the answer");
            }
            Double value = cells.numbers("NUMBER")[row];
            String label = cell.key().get("VALUE");
            Step members = Steps.of("members", "Rows in the cell", "rows", Map.of("rows", cells.integers("ROWS")[row]), cells.integers("ROWS")[row]);
            Plain.Fn fn = Plain.of(a.view()).get(label);
            List<Double> values = fn == null ? null : members(a, cells, row, fn);
            return new Explanation(cell, value, List.of(members, values == null ? CellSteps.opaque(label, AnalyticsBook.dataCell(row), value)
                    : CellSteps.figure(label, fn, values, value)));
        }
    }

    private Explanation explainChange(Request request, Cell cell, Control control) throws EngineException {
        Object c = changes(request, control);
        if (c instanceof Missing m) {
            throw new EngineException("ENG-3005", Kind.REFUSED, m.words());
        }
        Table t = (Table) c;
        for (int i = 0; i < t.rows(); i++) {
            if (t.texts("ROW")[i].equals(cell.key().get("ROW")) && t.texts("COLUMN")[i].equals(cell.key().get("COLUMN"))
                    && t.texts("VALUE")[i].equals(cell.key().get("VALUE")) && t.texts("BY")[i].equals(cell.key().get("BY"))) {
                if (t.isNull(cell.column(), i)) {
                    break;
                }
                Double before = t.isNull("BEFORE", i) ? null : t.numbers("BEFORE")[i];
                Double after = t.isNull("AFTER", i) ? null : t.numbers("AFTER")[i];
                return new Explanation(cell, t.numbers(cell.column())[i], CellSteps.change(cell.column(), i, before, after, t.numbers("CHANGE")[i]));
            }
        }
        throw new EngineException("ENG-3005", Kind.REFUSED, "the cell " + cell.key() + " is not a figure of the answer");
    }

    @Override
    public void workbook(Request request, OutputStream out, Control control) throws EngineException, IOException {
        Table cells = null;
        AnalyticsBook.Named named = null;
        try (Asked a = asked(request, view(request.params()), List.of("cells"))) {
            if (a.missing() == null) {
                cells = AnswerTables.cells(schema("cells"), query(a));
                limit(cells.rows());
                Map<String, Plain.Fn> plain = Plain.of(a.view());
                int row = AnalyticsBook.named(cells, plain.keySet(), (int) Math.min(Integer.MAX_VALUE, settings.workbookRows()));
                if (row >= 0) {
                    Plain.Fn fn = plain.get(cells.texts("VALUE")[row]);
                    List<Double> values = fn == null ? null : members(a, cells, row, fn);
                    named = new AnalyticsBook.Named(row, values == null ? null : fn.function(), values == null ? null : fn.field(), values);
                }
            }
        }
        Table changes = null;
        if (request.outputs().contains("changes")) {
            Object c = changes(request, control);
            if (c instanceof Table t) {
                changes = t;
                limit(t.rows());
            }
        }
        control.check();
        AnalyticsBook.write(out, cells, changes, named);
    }

    /** The workbook's Data sheet holds one row a table row: refused with the count when over {@code workbook-rows}. */
    private void limit(int rows) throws EngineException {
        if (rows > settings.workbookRows()) {
            throw new EngineException("ENG-5004", Kind.LIMIT, "the workbook would hold " + rows + " rows, more than the limit of " + settings.workbookRows()
                    + " (option workbook-rows)");
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            meter.sessionClosed();
        }
    }
}
