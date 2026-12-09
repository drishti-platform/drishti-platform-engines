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
package com.ash.drishtiplatform.engines.genomics;

import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.EngineBase;
import com.ash.drishtiplatform.api.engine.Descriptor;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.Filter;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.Inputs;
import com.ash.drishtiplatform.api.engine.MemoryBudget;
import com.ash.drishtiplatform.api.engine.Scan;
import com.ash.drishtiplatform.api.engine.Session;
import com.ash.drishtiplatform.api.engine.Snapshot;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The genomics showcase's computations as an engine ({@code genomics-workbench}). A session reads the rows of the study, sample, variant,
 * call, copy-number, protein and design contracts once; every request is computed within the rows its visibility lets through (by sample),
 * so one session serves every viewer. A table that is not there is an answer (NOT_FOUND with its name), never an error.
 */
public final class GenomicsEngine extends EngineBase {

    static final String ID = "genomics-workbench";

    public GenomicsEngine() {
        super(ID);
    }

    @Override
    public Session session(Snapshot snapshot, Inputs inputs, Control control) throws EngineException {
        requireServing();
        Descriptor d = descriptor();
        Map<String, List<V.Row>> tables = new LinkedHashMap<>();
        Map<String, List<String>> lacking = new LinkedHashMap<>();
        long bytes = 0;
        List<MemoryBudget.Reservation> holds = new ArrayList<>();
        try {
            for (Map.Entry<String, Descriptor.Input> e : d.inputs().entrySet()) {
                InputTable t = inputs.table(e.getKey());
                List<String> cols = e.getValue().columns();
                if (!t.present()) {
                    lacking.put(e.getKey(), List.of());
                    continue;
                }
                List<String> missing = cols.stream().filter(c -> !t.columns().contains(c)).toList();
                if (!missing.isEmpty()) {
                    lacking.put(e.getKey(), missing);
                    continue;
                }
                long per = d.limits().perRowBytes().getOrDefault(e.getKey(), 200L);
                holds.add(context().memory().reserve(Math.max(t.rows(), 0) * per + 4_096, e.getKey()));
                List<V.Row> rows = new ArrayList<>();
                t.scan(new Scan(cols, Filter.ALL, 4_096), b -> {
                    control.check();
                    rows.addAll(V.rows(b, cols));
                });
                tables.put(e.getKey(), rows);
                bytes += rows.size() * per;
            }
        } catch (EngineException | RuntimeException ex) {
            holds.forEach(MemoryBudget.Reservation::close);
            throw ex;
        }
        return new GenomicsSession(context(), meter(), d, snapshot, tables, lacking, bytes, holds);
    }
}
