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
package com.ash.drishtiplatform.engines.guards;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ash.drishtiplatform.api.engine.host.ClassFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The analytics engine (the pivot engine copied from the framework's drishti-bicompute) is bound by the engine guards that hold without a
 * host's help: it names no host and holds no mutable static state, EXCEPT the classes on {@link #EXEMPT}, each with the release that removes
 * it. The exemptions exist because clearing them means editing threads and connections, which is behaviour: the copy keeps the code as it ran
 * in i9f, and its proof is bit-for-bit against the recording. The list only shrinks: a class not on it, or one whose release has come, fails.
 */
class AnalyticsEngineTest {

    private static final String MODULE = "engine-analytics";
    private static final String PACKAGE = "com.ash.drishtiplatform.engines.analytics.";
    /** The release the exemptions are removed in (after Drill A: they change threads and connections, so they change behaviour). */
    private static final String REMOVAL = "i11";

    /** Exempt class (below the engine package) to the release that removes the exemption. */
    static final Map<String, String> EXEMPT = new TreeMap<>(Map.ofEntries(
            Map.entry("sql.DuckDbExecutor", REMOVAL),
            Map.entry("sql.TabularProvider", REMOVAL),
            Map.entry("lang.ScanEvaluator", REMOVAL),
            Map.entry("functions.Sketches", REMOVAL),
            Map.entry("live.LivePivots", REMOVAL),
            Map.entry("rollup.Rollups", REMOVAL),
            Map.entry("cluster.PartialGather", REMOVAL),
            Map.entry("custom.JavaPlugins", REMOVAL),
            Map.entry("custom.OfficialRun", REMOVAL),
            Map.entry("rachana.FunctionCataloguePage", REMOVAL)));

    private static final Set<String> MUTABLE = Set.of("Ljava/util/ArrayList;", "Ljava/util/HashMap;", "Ljava/util/HashSet;", "Ljava/util/LinkedList;",
            "Ljava/util/TreeMap;", "Ljava/util/TreeSet;", "Ljava/util/LinkedHashMap;", "Ljava/util/LinkedHashSet;",
            "Ljava/util/concurrent/ConcurrentHashMap;", "Ljava/lang/StringBuilder;", "Ljava/util/Random;");
    private static final Pattern HOST = Pattern.compile("com[./]ash[./]drishtiplatform[./]framework|org[./]springframework|jakarta[./]servlet|javax[./]servlet");

    @Test
    void theExemptionsAreOnlyClassesThatExist() {
        List<String> missing = new ArrayList<>();
        for (String c : EXEMPT.keySet()) {
            if (!Files.isRegularFile(Repo.JAVA.resolve(MODULE).resolve("src/main/java/" + PACKAGE.replace('.', '/') + c.replace('.', '/') + ".java"))) {
                missing.add(c);
            }
        }
        assertEquals(List.of(), missing, "exempt classes that are gone: remove them from the list");
    }

    @Test
    void noMutableStaticStateBeyondTheExemptions() throws Exception {
        Path classes = Repo.JAVA.resolve(MODULE).resolve("target/classes");
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(classes)) {
            out.add(MODULE + ": not built");
        } else {
            try (var s = Files.walk(classes)) {
                for (Path p : s.filter(x -> x.toString().endsWith(".class")).sorted().toList()) {
                    ClassFiles.Info info = ClassFiles.read(Files.readAllBytes(p));
                    String name = info.name().replace('/', '.');
                    String top = name.contains("$") ? name.substring(0, name.indexOf('$')) : name;
                    if (EXEMPT.containsKey(top.substring(PACKAGE.length()))) {
                        continue;
                    }
                    for (ClassFiles.Field f : info.fields()) {
                        if (f.isStatic() && !f.isSynthetic() && (!f.isFinal() || f.descriptor().startsWith("[") || MUTABLE.contains(f.descriptor()))) {
                            out.add(name + "." + f.name() + " " + f.descriptor());
                        }
                    }
                }
            }
        }
        assertEquals(List.of(), out, "mutable static state outside the exemption list");
    }

    @Test
    void namesNoHost() {
        List<String> out = new ArrayList<>();
        Path dir = Repo.JAVA.resolve(MODULE);
        List<Path> files = new ArrayList<>(Repo.files(dir.resolve("src"), ".java", ".yaml", ".properties"));
        files.addAll(Repo.files(dir.resolve("tck"), ".yaml"));
        files.addAll(Repo.files(dir.resolve("descriptor"), ".yaml"));
        for (Path p : files) {
            if (HOST.matcher(Repo.read(p)).find()) {
                out.add(Repo.rel(p));
            }
        }
        assertEquals(List.of(), out, "sources that name a host");
    }
}
