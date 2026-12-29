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
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/** Java's own sum of the generator's P&L vectors, one line a scenario: {@code java SumPnl.java <folder of .jsonl.gz> > java-sums.txt}. */
public class SumPnl {

    public static void main(String[] args) throws Exception {
        String mark = "\"PNL\": [";
        double[] sum = new double[0];
        try (var walk = Files.walk(Path.of(args[0]))) {
            for (Path f : walk.filter(p -> p.toString().endsWith(".jsonl.gz")).sorted().toList()) {
                try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8))) {
                    for (String line = in.readLine(); line != null; line = in.readLine()) {
                        int from = line.indexOf(mark) + mark.length();
                        String[] values = line.substring(from, line.indexOf(']', from)).split(",");
                        if (values.length > sum.length) {
                            sum = Arrays.copyOf(sum, values.length);
                        }
                        for (int s = 0; s < values.length; s++) {
                            sum[s] += Double.parseDouble(values[s].trim());
                        }
                    }
                }
            }
        }
        for (int s = 0; s < sum.length; s++) {
            System.out.println(s + " " + sum[s]);
        }
    }
}
