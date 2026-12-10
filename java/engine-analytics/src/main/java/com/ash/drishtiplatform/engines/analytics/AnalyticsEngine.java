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

import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.EngineBase;
import com.ash.drishtiplatform.api.engine.EngineContext;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.Inputs;
import com.ash.drishtiplatform.api.engine.Session;
import com.ash.drishtiplatform.api.engine.Snapshot;
import com.ash.drishtiplatform.engines.analytics.core.PivotCore;
import java.util.List;

/**
 * The analytics engine: the pivot engine ({@link PivotCore}) as an engine by contract. One open input ({@code tables}), one view document, four
 * outputs ({@code cells}, {@code members}, {@code changes}, {@code rows}). It holds no connection, no thread and no executor of its own, so
 * {@link #start} acquires nothing and the host's gates on {@link #suspend} and {@link #resume} are all it needs; a session holds nothing
 * between asks but the inputs' handle, so every ask reads its table as the caller and two visibilities never meet.
 *
 * <p>Registered through {@code META-INF/services}, it is hosted from the class path: the framework ships exactly one copy of these classes
 * (the statics and thread-locals of the pivot engine exist once), and the host refuses the same id in {@code lib/engines}.
 */
public final class AnalyticsEngine extends EngineBase {

    static final String ID = "analytics";

    private volatile Settings settings;

    /** The options, read once at {@link #init}. */
    record Settings(int maxCells, int maxHolisticCells, long maxRows, int batchRows, long workbookRows) {

        static Settings of(EngineContext c) {
            return new Settings((int) c.options().integer("max-cells"), (int) c.options().integer("max-holistic-cells"), c.options().integer("max-rows"),
                    (int) c.options().integer("batch-rows"), c.options().integer("workbook-rows"));
        }

        /** The pivot engine's settings: the defaults of a server, with this engine's cell budgets. */
        PivotCore.Settings pivot() {
            PivotCore.Settings d = PivotCore.Settings.defaults();
            return new PivotCore.Settings(maxCells, maxHolisticCells, d.busyCells(), d.minMembersPerCell(), d.provenanceKept(), d.localShards(),
                    d.confirmSeconds(), d.confirmRows());
        }
    }

    public AnalyticsEngine() {
        super(ID);
    }

    /** The options are read once; ones that do not read fail the engine (QRY-1003) with those words. */
    @Override
    protected void onInit(EngineContext context) throws EngineException {
        try {
            this.settings = Settings.of(context);
        } catch (RuntimeException e) {
            throw new EngineException("QRY-1003", Kind.REFUSED, "the analytics engine's options do not read: " + e.getMessage());
        }
    }

    @Override
    public Session session(Snapshot snapshot, Inputs inputs, Control control) throws EngineException {
        requireServing();
        return new AnalyticsSession(descriptor(), context(), meter(), settings, snapshot, inputs);
    }

    @Override
    public List<String> notes() {
        Settings s = settings;
        return s == null ? List.of() : List.of("pivot engine: up to " + s.maxCells() + " cells, " + s.maxRows() + " rows a request");
    }
}
