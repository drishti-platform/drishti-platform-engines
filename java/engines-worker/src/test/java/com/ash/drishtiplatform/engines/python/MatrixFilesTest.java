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
package com.ash.drishtiplatform.engines.python;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ash.drishtiplatform.api.engine.BatchSink;
import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.GroupScan;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.MappedInput;
import com.ash.drishtiplatform.api.engine.Scan;
import com.ash.drishtiplatform.api.engine.VectorScan;
import com.ash.drishtiplatform.api.engine.VectorSink;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The matrix of a vector column (rows padded to the widest, a missing vector as zeros with length -1) and the lease of a file. */
class MatrixFilesTest {

    @TempDir Path dir;

    private static InputTable vectors(double[]... rows) {
        return new InputTable() {
            @Override public String name() { return "pnl"; }
            @Override public boolean present() { return true; }
            @Override public Set<String> columns() { return Set.of("PNL"); }
            @Override public String stamp() { return "v1"; }
            @Override public long rows() { return rows.length; }
            @Override public void scan(Scan scan, BatchSink sink) { throw new AssertionError("not scanned"); }
            @Override public boolean offers(GroupScan scan) { return false; }
            @Override public void groups(GroupScan scan, BatchSink sink) { throw new AssertionError("not grouped"); }

            @Override public void vectors(VectorScan scan, VectorSink sink) {
                for (double[] r : rows) {
                    sink.row("id", r == null ? new double[0] : r, r == null ? -1 : r.length, new String[0]);
                }
            }
        };
    }

    private static double[] doubles(Path file) throws Exception {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
        double[] out = new double[b.remaining() / 8];
        b.asDoubleBuffer().get(out);
        return out;
    }

    private static int[] ints(Path file) throws Exception {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
        int[] out = new int[b.remaining() / 4];
        b.asIntBuffer().get(out);
        return out;
    }

    private static Control none() {
        return new Control() {
            @Override public boolean cancelled() { return false; }
            @Override public void check() { }
            @Override public java.time.Instant deadline() { return java.time.Instant.MAX; }
            @Override public void progress(double fraction, String words) { }
            @Override public void interim(com.ash.drishtiplatform.api.engine.Answer answer) { }
        };
    }

    @Test
    void rowsAreWrittenInOrderPaddedToTheWidest() throws Exception {
        Path m = dir.resolve("x.matrix");
        Path len = dir.resolve("x.len");
        MatrixFiles.Matrix got = MatrixFiles.write(vectors(new double[] {1, 2, 3}, null, new double[] {4}), "PNL", m, len, 10, 1 << 20, none());
        assertThat(got.rows()).isEqualTo(3);
        assertThat(got.width()).isEqualTo(3);
        assertThat(doubles(m)).containsExactly(1, 2, 3, 0, 0, 0, 4, 0, 0);
        assertThat(ints(len)).containsExactly(3, -1, 1);
    }

    @Test
    void theRowAndByteBoundsAreRefusedInWords() {
        InputTable two = vectors(new double[] {1, 2}, new double[] {3, 4});
        assertThatThrownBy(() -> MatrixFiles.write(two, "PNL", dir.resolve("a"), dir.resolve("al"), 1, 1 << 20, none()))
                .isInstanceOf(EngineException.class).hasMessageContaining("max-input-rows");
        assertThatThrownBy(() -> MatrixFiles.write(two, "PNL", dir.resolve("b"), dir.resolve("bl"), 10, 20, none()))
                .isInstanceOf(EngineException.class).hasMessageContaining("max-input-mb");
    }

    @Test
    void aLeaseNamesTheRealFileAndItsIdentity() throws Exception {
        Path f = Files.write(dir.resolve("h.arrow"), new byte[] {1, 2, 3});
        Map<String, Object> lease = Leases.of(MappedInput.held(f, Map.of("A", "n:A"), () -> { }));
        assertThat(lease).containsEntry("kind", "ARROW_FILE").containsEntry("size", 3L).containsEntry("path", f.toRealPath().toString())
                .containsEntry("fields", Map.of("A", "n:A")).containsEntry("whole", true);
        assertThat(List.copyOf(lease.keySet())).contains("dev", "ino", "mtime_ns");
        assertThatThrownBy(() -> Leases.of(MappedInput.arrowFile(dir.resolve("gone")))).isInstanceOf(java.io.IOException.class);
    }
}
