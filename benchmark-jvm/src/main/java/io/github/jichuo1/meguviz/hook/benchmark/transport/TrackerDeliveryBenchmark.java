// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmark.transport;

import io.github.jichuo1.meguviz.hook.core.CallbackExceptionTracker;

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

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Queue snapshot and acknowledged-prefix removal in CallbackExceptionTracker with N pending
 * events and an in-memory transport. The *All benchmarks refill N events in an untimed
 * per-invocation setup (JMH Level.Invocation timestamp overhead applies to small N).
 * See {@link TrackerSteadyStateBenchmark} for a variant without per-invocation setup.
 * The drain benchmarks include the final short or empty delivery. For a 64-record queue use
 * {@code -p capacity=64 -p pending=64}; for a large backlog use equal values of 4096.
 * Refilling is outside the timed operation but can still affect allocation and GC observations.
 * The sink does no I/O, serialization or consumer-specific aggregation. Host JVM only.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(1)
public class TrackerDeliveryBenchmark {
    @Param({"1", "16", "128"})
    public int pending;

    /** The default preserves the queue capacity of the original full-batch benchmarks. */
    @Param({"1024"})
    public int capacity;

    private static final int DELIVERY_LIMIT = 32;
    private CallbackExceptionTracker tracker;
    private CallbackExceptionTracker.Transport acceptRecord;
    private TraceFixtures.Producer producer;
    private CallbackExceptionTracker.BatchTransport acceptAll;
    private CallbackExceptionTracker.BatchTransport acceptPrefix;
    private long sink;

    @Setup(Level.Trial)
    public void setUp() {
        if (pending < 1 || pending > capacity) throw new IllegalArgumentException("pending outside queue capacity");
        tracker = new CallbackExceptionTracker("bench-tracker", capacity);
        producer = new TraceFixtures.Producer(tracker, "bench.tracker.hook",
                new TraceFixtures.SyntheticFailure("bench", 4));
        acceptAll = this::all;
        acceptRecord = event -> sink += event.timeNanos();
        acceptPrefix = events -> {
            for (int i = 0; i < events.size(); i++) sink += events.get(i).timeNanos();
            return events.size();
        };
    }

    private int all(List<CallbackExceptionTracker.Event> events) {
        sink += events.get(events.size() - 1).timeNanos();
        return events.size();
    }

    @Setup(Level.Invocation)
    public void refill() {
        sink = 0L;
        for (int i = tracker.pendingCount(); i < pending; i++) producer.capture();
    }

    /** Per-record acknowledgement, repeated until fewer than 32 records were delivered. */
    @Benchmark
    public long drainRecords32() throws Exception {
        int total = 0;
        int count;
        do {
            count = tracker.deliver(acceptRecord, DELIVERY_LIMIT);
            total += count;
        } while (count == DELIVERY_LIMIT);
        if (total != pending) throw new AssertionError("record count changed");
        return sink;
    }

    /** Positive-prefix acknowledgement with identical per-event consumption and drain limits. */
    @Benchmark
    public long drainBatches32() throws Exception {
        int total = 0;
        int count;
        do {
            count = tracker.deliverBatch(acceptPrefix, DELIVERY_LIMIT);
            total += count;
        } while (count == DELIVERY_LIMIT);
        if (total != pending) throw new AssertionError("batch count changed");
        return sink;
    }

    @Benchmark
    public int tryDeliverAll() throws Exception {
        return tracker.tryDeliverBatch(acceptAll, pending).acceptedCount();
    }

    @Benchmark
    public int deliverBatchAll() throws Exception {
        return tracker.deliverBatch(acceptAll, pending);
    }
}
