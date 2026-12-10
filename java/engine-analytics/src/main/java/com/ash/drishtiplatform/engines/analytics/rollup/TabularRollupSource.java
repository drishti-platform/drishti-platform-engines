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
package com.ash.drishtiplatform.engines.analytics.rollup;

import com.ash.drishtiplatform.engines.analytics.sql.ForwardingTabularSource;
import com.ash.drishtiplatform.api.analytics.preview.AggregationPlan;
import com.ash.drishtiplatform.api.analytics.preview.Partials;
import com.ash.drishtiplatform.api.analytics.preview.PivotView;
import com.ash.drishtiplatform.engines.analytics.functions.Sketches;
import com.ash.drishtiplatform.api.analytics.preview.PivotProvider;
import com.ash.drishtiplatform.api.analytics.preview.Viewer;
import com.ash.drishtiplatform.engines.analytics.sql.DuckDbExecutor;
import com.ash.drishtiplatform.engines.analytics.sql.TabularProvider;
import com.ash.drishtiplatform.engines.analytics.sql.TabularSource;
import java.util.List;
import java.util.Map;

/**
 * Rollups over the tabular provider's sources: read as the system viewer (every row), the version the source states, the parts of a source
 * that lists its files ({@link Parted}: a direct lake route) so a load that appends files refreshes only theirs; a source that does not is
 * rebuilt whole when its version moves. A person is unrestricted when the source opened for them hides no field and has no row rule.
 */
public final class TabularRollupSource implements RollupSource {

    /**
     * A tabular source that lists its parts (the files of the version read) and reads only some of them: incremental refresh on load.
     */
    public interface Parted {
        List<Part> parts();

        /** The relation over {@code parts} only, the same columns as the whole. */
        TabularSource.Relation relation(DuckDbExecutor exec, List<String> parts);

        /** True when the plan reads the parts' columns (false: a document plan reads the documents, never part by part). */
        default boolean parted(AggregationPlan plan) {
            return true;
        }
    }

    private final TabularProvider provider;
    private final Viewer system;

    /** @param system the viewer that reads every row (the host's system identity) */
    public TabularRollupSource(TabularProvider provider, Viewer system) {
        this.provider = provider;
        this.system = system;
    }

    @Override
    public PivotProvider provider() {
        return provider;
    }

    @Override
    public boolean unrestricted(Viewer v, String source, String date) {
        TabularSource s = provider.resolver().open(v, source, date);
        if (s.masked() > 0) {
            return false;
        }
        TabularSource.Relation r = s.relation(provider.executor());
        return r.rowRules() == null || r.rowRules().isBlank();
    }

    @Override
    public String dataVersion(String source, String date) {
        return provider.resolver().open(system, source, date).version();
    }

    @Override
    public String latestDate(String source) {
        return provider.resolver().open(system, source, null).date();
    }

    @Override
    public List<Part> parts(String source, String date) {
        TabularSource s = provider.resolver().open(system, source, date);
        return s instanceof Parted p ? p.parts() : List.of();
    }

    @Override
    public List<Part> parts(String source, String date, AggregationPlan plan) {
        TabularSource s = provider.resolver().open(system, source, date);
        return s instanceof Parted p && p.parted(plan) ? p.parts() : List.of();
    }

    @Override
    public RollupDef prepared(RollupDef d) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("source", d.source());
        m.put("rows", d.grain());
        List<Map<String, Object>> values = new java.util.ArrayList<>();
        for (String f : d.functions()) {
            String t = f.strip();
            values.add(Map.of("measure", t.endsWith(Sketches.MARK.strip()) ? t.substring(0, t.length() - 1).strip() : t));
        }
        m.put("values", values);
        PivotView v = provider.prepare(system, PivotView.parse(m));
        List<String> fns = new java.util.ArrayList<>();
        for (int i = 0; i < d.functions().size(); i++) {
            fns.add(v.values().get(i).measure() + (d.functions().get(i).strip().endsWith(Sketches.MARK.strip()) ? Sketches.MARK : ""));
        }
        return new RollupDef(d.id(), d.source(), v.rows().stream().map(com.ash.drishtiplatform.api.analytics.preview.Dim::id).toList(), fns, d.dates(), d.title());
    }

    @Override
    public Partials evaluate(AggregationPlan plan, List<String> parts) {
        return evaluateAs(system, plan, parts);
    }

    @Override
    public Partials evaluateAs(Viewer viewer, AggregationPlan plan, List<String> parts) {
        if (parts == null) {
            return provider.evaluate(viewer, plan);
        }
        TabularSource.Resolver base = provider.resolver();
        TabularSource.Resolver only = new TabularSource.Resolver() {
            @Override
            public Map<String, String> sources(Viewer v) {
                return base.sources(v);
            }

            @Override
            public boolean serves(String source) {
                return base.serves(source);
            }

            @Override
            public TabularSource open(Viewer v, String source, String date) {
                TabularSource s = base.open(v, source, date);
                if (!(s instanceof Parted p)) {
                    throw new IllegalStateException(source + " lists no parts");
                }
                return new ForwardingTabularSource(s) {
                    @Override
                    public String version() {
                        return s.version() + "|parts " + parts.size();
                    }

                    @Override
                    public long rows() {
                        return -1;
                    }

                    @Override
                    public long bytes() {
                        return -1;
                    }

                    @Override
                    public Map<String, Object> notes() {
                        return s.notes();
                    }

                    @Override
                    public Relation relation(DuckDbExecutor exec) {
                        return p.relation(exec, parts);
                    }

                    @Override
                    public Relation relation(DuckDbExecutor exec, AggregationPlan plan) {
                        return p.relation(exec, parts);
                    }

                    @Override
                    public PivotView prepare(PivotView view) {
                        return s.prepare(view);
                    }
                };
            }
        };
        return new TabularProvider(provider.executor(), only).evaluate(viewer, plan);
    }
}
