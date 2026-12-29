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

import com.ash.drishtiplatform.api.engine.MappedInput;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;

/**
 * The holds of one request on the host's files, taken by reads that run at the same time: closing lets go of every one, and a hold that arrives
 * after that is let go at once. {@link #readAll} never returns, normally or not, while a read it started is still running.
 */
final class Holds implements AutoCloseable {

    private final List<MappedInput> held = new ArrayList<>();
    private boolean closed;

    /** Keeps the hold until {@link #close}; false, the hold let go already, when the request is over. */
    boolean keep(MappedInput input) {
        synchronized (this) {
            if (!closed) {
                held.add(input);
                return true;
            }
        }
        input.close();
        return false;
    }

    @Override
    public void close() {
        List<MappedInput> all;
        synchronized (this) {
            closed = true;
            all = new ArrayList<>(held);
            held.clear();
        }
        all.forEach(MappedInput::close);
    }

    /**
     * Runs the reads on {@code executor}, the calling thread taking its share, and returns their finished tasks. When the caller is interrupted
     * the reads not yet started never start and the started ones are waited for, so nothing still writes or takes a hold afterwards.
     */
    static <T> List<FutureTask<T>> readAll(Executor executor, List<Callable<T>> reads) throws InterruptedException {
        Gate gate = new Gate();
        List<FutureTask<T>> tasks = reads.stream().map(r -> new FutureTask<T>(() -> gate.run(r))).toList();
        try {
            for (int i = 1; i < tasks.size(); i++) {
                try {
                    executor.execute(tasks.get(i));
                } catch (RejectedExecutionException e) {
                    break;                                       // run below on this thread
                }
            }
            for (FutureTask<T> task : tasks) {
                task.run();                                      // nothing when another thread has it
                try {
                    task.get();
                } catch (ExecutionException e) {
                    // the caller reads it from the task
                }
            }
            return tasks;
        } finally {
            tasks.forEach(t -> t.cancel(false));                 // no effect on a finished one
            gate.shut();
        }
    }

    /** Counts the reads inside; once shut no more enter, and shutting waits for those inside. */
    private static final class Gate {
        private int inside;
        private boolean shut;

        <T> T run(Callable<T> read) throws Exception {
            synchronized (this) {
                if (shut) {
                    return null;
                }
                inside++;
            }
            try {
                return read.call();
            } finally {
                synchronized (this) {
                    inside--;
                    notifyAll();
                }
            }
        }

        synchronized void shut() {
            shut = true;
            boolean interrupted = false;
            while (inside > 0) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
