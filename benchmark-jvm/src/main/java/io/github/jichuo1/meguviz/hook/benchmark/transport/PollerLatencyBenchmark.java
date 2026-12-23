// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmark.transport;

import io.github.jichuo1.meguviz.hook.core.CallbackExceptionTracker;
import io.github.jichuo1.meguviz.hook.core.TraceBatchPoller;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/**
 * End-to-end capture -> transport-accepted latency through TraceBatchPoller on a real
 * single-thread ScheduledThreadPoolExecutor. Each sampled operation captures {@code burst}
 * events on the benchmark thread (standing in for a hook thread) and spins until the in-memory
 * transport has accepted all of them. An untimed per-invocation setup parks for a random fraction
 * of the poll interval so arrivals are not phase-locked to poll ticks.
 *
 * <p>config = pollMillis/waitMillis/triggerCount; 10/15/16 is a wait that is not a multiple of the
 * poll interval, so a single record below the trigger is quantized to the next tick (about 20 ms).
 * wake=signal wires the tracker's opt-in
 * CaptureSignal to TraceBatchPoller.requestPoll (one coalesced executor submission on the
 * capturing thread); wake=none is the default periodic polling. expiry=deadline adds the opt-in
 * one-shot evaluation at observedAt + wait (TraceBatchPoller.WaitExpiry.DEADLINE). Host JVM only: no Binder, ART,
 * device scheduler or power management is represented, and the spin-wait adds no wake-up latency.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(1)
public class PollerLatencyBenchmark {
    @Param({"2/0/1", "10/0/1", "5/20/16", "10/15/16"})
    public String config;

    @Param({"1", "16"})
    public int burst;

    @Param({"none", "signal"})
    public String wake;

    /**
     * poll = WaitExpiry.NEXT_POLL (default), deadline = WaitExpiry.DEADLINE, round1 = verbatim
     * round-1 poller copy (Round1Poller, periodic semantics) for a same-run A/B of the default path.
     */
    @Param({"poll", "deadline", "round1"})
    public String expiry;

    private ScheduledThreadPoolExecutor executor;
    private CallbackExceptionTracker tracker;
    private TraceFixtures.Producer producer;
    private TraceBatchPoller poller;
    private Round1Poller round1;
    private final AtomicLong delivered = new AtomicLong();
    private long expected;
    private long pollNanos;

    @Setup(Level.Trial)
    public void setUp() {
        String[] parts = config.split("/");
        long pollMillis = Long.parseLong(parts[0]);
        long waitMillis = Long.parseLong(parts[1]);
        int trigger = Integer.parseInt(parts[2]);
        pollNanos = TimeUnit.MILLISECONDS.toNanos(pollMillis);
        executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "bench-trace-poller");
            thread.setDaemon(true);
            return thread;
        });
        AtomicReference<TraceBatchPoller> target = new AtomicReference<TraceBatchPoller>();
        AtomicReference<Round1Poller> round1Target = new AtomicReference<Round1Poller>();
        tracker = "signal".equals(wake)
                ? new CallbackExceptionTracker("bench-latency", 4096, () -> {
                    TraceBatchPoller current = target.get();
                    if (current != null) current.requestPoll();
                    Round1Poller old = round1Target.get();
                    if (old != null) old.requestPoll();
                })
                : new CallbackExceptionTracker("bench-latency", 4096);
        producer = new TraceFixtures.Producer(tracker, "bench.latency.hook",
                new TraceFixtures.SyntheticFailure("latency", 4));
        CallbackExceptionTracker.BatchTransport transport = this::accept;
        if ("round1".equals(expiry)) {
            round1 = Round1Poller.startDraining(executor, tracker, transport, trigger, 64, 4,
                    pollMillis, waitMillis, TimeUnit.MILLISECONDS);
            round1Target.set(round1);
        } else {
            poller = TraceBatchPoller.startDraining(executor, tracker, transport, trigger, 64, 4,
                    pollMillis, waitMillis, TimeUnit.MILLISECONDS, System::nanoTime,
                    "deadline".equals(expiry) ? TraceBatchPoller.WaitExpiry.DEADLINE
                            : TraceBatchPoller.WaitExpiry.NEXT_POLL);
            target.set(poller);
        }
    }

    private int accept(List<CallbackExceptionTracker.Event> events) {
        delivered.addAndGet(events.size());
        return events.size();
    }

    @TearDown(Level.Trial)
    public void tearDown() {
        Throwable failure;
        if (round1 != null) {
            round1.close();
            failure = round1.lastFailure();
        } else {
            poller.close();
            failure = poller.lastFailure();
        }
        executor.shutdownNow();
        if (failure != null) throw new IllegalStateException(failure);
    }

    @Setup(Level.Invocation)
    public void randomPhase() {
        LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(pollNanos));
    }

    @Benchmark
    public long captureToAccepted() {
        for (int i = 0; i < burst; i++) producer.capture();
        expected += burst;
        long start = System.nanoTime();
        while (delivered.get() < expected) {
            Thread.onSpinWait();
            if (System.nanoTime() - start > TimeUnit.SECONDS.toNanos(10)) {
                throw new IllegalStateException("not delivered: " + (round1 != null
                        ? round1.state() + " " + round1.lastFailure() : poller.state() + " " + poller.lastFailure()));
            }
        }
        return expected;
    }
}
