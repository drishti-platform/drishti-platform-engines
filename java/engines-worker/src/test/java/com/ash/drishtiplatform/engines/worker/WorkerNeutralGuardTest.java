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
 * The shell stays language-neutral: no string literal of this module names a language or a source file of one, except in {@code WorkerKinds}, the one
 * table (a Rust worker later is one row there). Comments, identifiers and the legacy package name that the unchanged tests of the python engine freeze
 * are not literals. And nothing on the wire is a language's object format.
 */
class WorkerNeutralGuardTest {

    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");
    private static final Pattern LANGUAGE = Pattern.compile("(?i)python|\\.py\\b|pickle|rust\\b");

    private static List<Path> sources() throws IOException {
        try (Stream<Path> s = Files.walk(Path.of("src/main/java"))) {
            return s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }

    /** The source without block and line comments (text blocks are not used in this module). */
    static String withoutComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)(^|[^:\"])//.*$", "$1");
    }

    @Test
    void noStringLiteralNamesALanguageOutsideTheKindsTable() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path p : sources()) {
            if (p.getFileName().toString().equals("WorkerKinds.java")) {
                continue;
            }
            String code = withoutComments(Files.readString(p));
            for (Matcher m = LITERAL.matcher(code); m.find(); ) {
                if (LANGUAGE.matcher(m.group(1)).find()) {
                    found.add(p.getFileName() + ": \"" + m.group(1) + "\"");
                }
            }
        }
        assertThat(found).as("string literals that name a language; the language belongs in WorkerKinds only").isEmpty();
    }

    @Test
    void theGuardSeesALanguageInALiteral() {
        String code = withoutComments("String s = \"the python engine\"; // not this \"python\"");
        Matcher m = LITERAL.matcher(code);
        assertThat(m.find()).isTrue();
        assertThat(LANGUAGE.matcher(m.group(1)).find()).isTrue();
    }

    @Test
    void theKindsTableStillNamesItsLanguage() throws IOException {
        assertThat(Files.readString(Path.of("src/main/java/com/ash/drishtiplatform/engines/worker/WorkerKinds.java"))).contains("\"python\"");
    }
}
