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

import com.ash.drishtiplatform.api.engine.Control;
import com.ash.drishtiplatform.api.engine.EngineException;
import com.ash.drishtiplatform.api.engine.EngineException.Kind;
import com.ash.drishtiplatform.api.engine.Filter;
import com.ash.drishtiplatform.api.engine.InputTable;
import com.ash.drishtiplatform.api.engine.VectorScan;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;

/**
 * A vector column of the caller's rows as a raw row-major FLOAT64 matrix file (and each row's own length, int32, -1 for a row without a
 * vector), written a row at a time: no matrix is ever held in memory. Rows are in the input's scan order, so row i of the matrix is row i of
 * the scalar columns.
 */
public final class MatrixFiles {

    /** What was written: {@code rows} rows of {@code width} doubles ({@code bytes} of matrix and lengths). */
    public record Matrix(int rows, int width, long bytes) {
    }

    private MatrixFiles() {
    }

    /**
     * Writes {@code table}'s vector {@code column} to {@code matrix} and its lengths to {@code lengths}. More than {@code maxRows} rows
     * (PYT-2010) or more than {@code maxBytes} is refused in words.
     */
    public static Matrix write(InputTable table, String column, Path matrix, Path lengths, int maxRows, long maxBytes, Control control)
            throws EngineException {
        try (Rows out = new Rows(table.name(), matrix, maxRows, maxBytes, control)) {
            table.vectors(new VectorScan(column, List.of(), Filter.ALL), (id, values, length, texts) -> out.add(values, length));
            return out.finish(lengths);
        } catch (Refused e) {
            throw e.cause;
        } catch (IOException | UncheckedIOException e) {
            throw new EngineException("ENG-7010", Kind.FAILED, "the matrix of " + table.name() + " could not be written (" + e.getMessage() + ")");
        }
    }

    /** A refusal raised inside the row sink, which cannot throw a checked exception. */
    private static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient EngineException cause;

        Refused(EngineException cause) {
            super(cause.getMessage(), cause, false, false);
            this.cause = cause;
        }
    }

    /** The rows as they arrive, each at its own length; padded to the widest at the end when they differ. */
    private static final class Rows implements AutoCloseable {
        private final String name;
        private final Path matrix;
        private final int maxRows;
        private final long maxBytes;
        private final Control control;
        private final FileChannel channel;
        private int[] lengths = new int[1_024];
        private ByteBuffer row = ByteBuffer.allocate(8 * 1_024).order(ByteOrder.LITTLE_ENDIAN);
        private int rows;
        private int width;
        private long bytes;

        Rows(String name, Path matrix, int maxRows, long maxBytes, Control control) throws IOException {
            this.name = name;
            this.matrix = matrix;
            this.maxRows = maxRows;
            this.maxBytes = maxBytes;
            this.control = control;
            this.channel = FileChannel.open(matrix, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        }

        void add(double[] values, int length) {
            try {
                control.check();
                if (rows >= maxRows) {
                    throw new EngineException(Codes.FRAME_LIMIT, Kind.LIMIT, "the frame " + name + " has more than " + maxRows
                            + " rows (option max-input-rows): group or filter it first, or make the date hot");
                }
                int n = Math.max(length, 0);
                bytes += 8L * n + 4;
                if (bytes > maxBytes) {
                    throw tooBig(name, maxBytes);
                }
            } catch (EngineException e) {
                throw new Refused(e);
            }
            int n = Math.max(length, 0);
            if (row.capacity() < 8 * n) {
                row = ByteBuffer.allocate(8 * n).order(ByteOrder.LITTLE_ENDIAN);
            }
            row.clear();
            row.asDoubleBuffer().put(values, 0, n);
            row.limit(8 * n);
            write(channel, row);
            if (rows == lengths.length) {
                lengths = Arrays.copyOf(lengths, rows * 2);
            }
            lengths[rows++] = length;
            width = Math.max(width, n);
        }

        Matrix finish(Path lengthsFile) throws IOException, EngineException {
            channel.close();
            int w = Math.max(width, 1);
            long size = 8L * w * rows;
            if (size + 4L * rows > maxBytes) {
                throw tooBig(name, maxBytes);
            }
            boolean ragged = false;
            for (int i = 0; i < rows && !ragged; i++) {
                ragged = lengths[i] != w;
            }
            if (ragged && rows > 0) {
                pad(w);
            }
            ByteBuffer l = ByteBuffer.allocate(4 * rows).order(ByteOrder.LITTLE_ENDIAN);
            l.asIntBuffer().put(lengths, 0, rows);
            Files.write(lengthsFile, l.array());
            return new Matrix(rows, w, size + 4L * rows);
        }

        /** Writes the rows again, each padded with zeros to {@code w}. */
        private void pad(int w) throws IOException {
            Path padded = matrix.resolveSibling(matrix.getFileName() + ".padded");
            try (FileChannel in = FileChannel.open(matrix, StandardOpenOption.READ);
                    FileChannel out = FileChannel.open(padded, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer full = ByteBuffer.allocate(8 * w);
                for (int i = 0; i < rows; i++) {
                    full.clear();
                    full.limit(8 * Math.max(lengths[i], 0));
                    while (full.hasRemaining()) {
                        if (in.read(full) < 0) {
                            throw new IOException("the rows ended early");
                        }
                    }
                    full.limit(full.capacity());
                    Arrays.fill(full.array(), full.position(), full.capacity(), (byte) 0);
                    full.position(0);
                    write(out, full);
                }
            }
            Files.move(padded, matrix, StandardCopyOption.REPLACE_EXISTING);
        }

        private static void write(FileChannel ch, ByteBuffer b) {
            try {
                while (b.hasRemaining()) {
                    ch.write(b);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }

    /** The refusal of inputs over the pool's bound on written bytes. */
    public static EngineException tooBig(String input, long maxBytes) {
        return new EngineException(Codes.FRAME_LIMIT, Kind.LIMIT, "the inputs of this request are over " + (maxBytes >> 20) + " MB written (at "
                + input + "): make the date hot so it is read in place, or raise the option max-input-mb");
    }
}
