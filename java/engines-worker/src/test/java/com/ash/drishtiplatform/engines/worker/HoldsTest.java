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

import com.ash.drishtiplatform.api.engine.MappedInput;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class HoldsTest {

    private static MappedInput lease(AtomicInteger released) {
        return MappedInput.held(Path.of("/hot/items.arrow"), Map.of("A", "n:A"), released::incrementAndGet);
    }

    @Test
    void aHoldThatArrivesAfterCloseIsLetGoAtOnce() {
        AtomicInteger released = new AtomicInteger();
        Holds holds = new Holds();
        assertThat(holds.keep(lease(released))).isTrue();
        assertThat(released).hasValue(0);
        holds.close();
        assertThat(released).hasValue(1);
        assertThat(holds.keep(lease(released))).isFalse();
        assertThat(released).hasValue(2);
        holds.close();
        assertThat(released).as("once each").hasValue(2);
    }

    @Test
    void anInterruptedRequestWaitsForTheStartedReadsAndLeaksNoHold() throws Exception {
        AtomicInteger released = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            Thread request = new Thread(() -> {
                try (Holds holds = new Holds()) {
                    List<Callable<Boolean>> reads = List.of(() -> started.await(10, TimeUnit.SECONDS), () -> {
                        started.countDown();
                        finish.await(10, TimeUnit.SECONDS);
                        return holds.keep(lease(released));
                    });
                    Holds.readAll(pool, reads);
                } catch (InterruptedException e) {
                    thrown.set(e);
                }
            });
            request.start();
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            request.interrupt();
            request.join(200);
            assertThat(request.isAlive()).as("waits for the read it started").isTrue();
            finish.countDown();
            request.join(10_000);
            assertThat(request.isAlive()).isFalse();
            assertThat(thrown.get()).isInstanceOf(InterruptedException.class);
            assertThat(released).hasValue(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
