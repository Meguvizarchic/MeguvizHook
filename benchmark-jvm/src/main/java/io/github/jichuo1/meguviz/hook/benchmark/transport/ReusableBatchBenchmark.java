// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmark.transport;

import io.github.jichuo1.meguviz.hook.core.BatchTraceTransport;
import io.github.jichuo1.meguviz.hook.core.CallbackExceptionTracker;
import io.github.jichuo1.meguviz.hook.core.JsonLineTraceTransport;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

/** Same bounded frame and records, stateless vs explicit reusable encoder. Host JVM only. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ReusableBatchBenchmark {
    @Param({"1", "16", "128"}) public int records;
    private List<CallbackExceptionTracker.Event> events;
    private CallbackExceptionTracker.BatchTransport owned, sliced;
    private BatchTraceTransport.Session reusedOwned, reusedSliced;

    @Setup(Level.Trial) public void setup(Blackhole sink) throws Exception {
        events = Collections.unmodifiableList(TraceFixtures.events(records, null, 6));
        JsonLineTraceTransport.RecordWriter ownedWriter = bytes -> sink.consume(bytes);
        JsonLineTraceTransport.SlicedRecordWriter slicedWriter = (buffer, offset, length) -> {
            sink.consume(buffer); sink.consume(offset); sink.consume(length);
        };
        owned = BatchTraceTransport.sender(ownedWriter, false, 1, 65536, 1024);
        sliced = BatchTraceTransport.sender(slicedWriter, false, 1, 65536, 1024);
        reusedOwned = BatchTraceTransport.newSession(ownedWriter, false, 1, 65536, 1024);
        reusedSliced = BatchTraceTransport.newSession(slicedWriter, false, 1, 65536, 1024);
        if (owned.sendBatch(events) != records || sliced.sendBatch(events) != records ||
                reusedOwned.sendBatch(events) != records || reusedSliced.sendBatch(events) != records) {
            throw new IllegalStateException("all records must fit the same frame");
        }
    }
    @TearDown(Level.Trial) public void close() { reusedOwned.close(); reusedSliced.close(); }
    @Benchmark public int statelessOwned() throws Exception { return owned.sendBatch(events); }
    @Benchmark public int reusableOwned() throws Exception { return reusedOwned.sendBatch(events); }
    @Benchmark public int statelessSliced() throws Exception { return sliced.sendBatch(events); }
    @Benchmark public int reusableSliced() throws Exception { return reusedSliced.sendBatch(events); }
}
