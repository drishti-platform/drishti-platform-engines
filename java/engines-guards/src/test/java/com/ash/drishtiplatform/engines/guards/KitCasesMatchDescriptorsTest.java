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
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A kit run that matches no case passes, so a case that names another engine is a run that proves nothing. For every module that holds an
 * engine descriptor (found on disk, not listed: the analytics engine escaped the list once): its kit cases sit in {@code tck/cases/<id>/},
 * every case file says {@code engine: <id>} and {@code suite: <id>/<file>}, and its kit integration test asserts the case count.
 */
class KitCasesMatchDescriptorsTest {

    private static final Pattern ID = Pattern.compile("(?m)^id: ([a-z][a-z0-9-]*)$");
    private static final Pattern ENGINE = Pattern.compile("(?m)^engine: (\\S+)\\s*$");
    private static final Pattern SUITE = Pattern.compile("(?m)^suite: (\\S+)\\s*$");

    @Test
    void everyEnginesKitCasesNameThatEngineAndTheKitTestCountsThem() throws IOException {
        List<String> problems = new ArrayList<>();
        int modules = 0;
        for (Path base : List.of(Repo.JAVA, Repo.ROOT.resolve("python"))) {
            if (!Files.isDirectory(base)) {
                continue;
            }
            try (Stream<Path> s = Files.list(base)) {
                for (Path module : s.sorted().toList()) {
                    Path folder = module.resolve("src/main/resources/META-INF/drishti-engine");
                    if (!Files.isDirectory(folder)) {
                        continue;
                    }
                    for (Path descriptor : Repo.files(folder, ".engine.yaml")) {
                        modules++;
                        check(module, descriptor, problems);
                    }
                }
            }
        }
        assertFalse(modules == 0, "no engine module found: the guard looks in the wrong place");
        assertEquals(List.of(), problems);
    }

    private static void check(Path module, Path descriptor, List<String> problems) throws IOException {
        String name = Repo.rel(module);
        Matcher id = ID.matcher(Repo.read(descriptor));
        if (!id.find()) {
            problems.add(name + ": the descriptor has no id");
            return;
        }
        String engine = id.group(1);
        Path cases = module.resolve("tck/cases");
        if (!Files.isDirectory(cases.resolve(engine))) {
            problems.add(name + ": no tck/cases/" + engine + "/ (the folder is named after the descriptor id " + engine + ")");
        }
        List<Path> files = Repo.files(cases, ".yaml");
        if (Repo.files(cases.resolve(engine), ".yaml").isEmpty()) {
            problems.add(name + ": tck/cases/" + engine + "/ holds no case file");
        }
        for (Path f : files) {
            String text = Repo.read(f);
            String where = name + ": " + Repo.rel(f).substring(Repo.rel(module).length() + 1);
            String stem = f.getFileName().toString().replaceFirst("\\.yaml$", "");
            if (!f.getParent().equals(cases.resolve(engine))) {
                problems.add(where + " is in folder " + f.getParent().getFileName() + ", the descriptor id is " + engine);
            }
            Matcher e = ENGINE.matcher(text);
            if (!e.find() || !e.group(1).equals(engine)) {
                problems.add(where + " says engine " + (e.reset().find() ? e.group(1) : "nothing") + ", the descriptor id is " + engine);
            }
            Matcher su = SUITE.matcher(text);
            if (!su.find() || !su.group(1).equals(engine + "/" + stem)) {
                problems.add(where + " says suite " + (su.reset().find() ? su.group(1) : "nothing") + ", expected " + engine + "/" + stem);
            }
        }
        boolean counted = Repo.files(module.resolve("src/test"), "KitIT.java").stream()
                .map(Repo::read).anyMatch(t -> t.contains("KitRun.") && t.contains(".cases()"));
        if (!counted) {
            problems.add(name + ": no *KitIT.java runs KitRun and asserts .cases() (a run that matches no case must fail)");
        }
    }
}
