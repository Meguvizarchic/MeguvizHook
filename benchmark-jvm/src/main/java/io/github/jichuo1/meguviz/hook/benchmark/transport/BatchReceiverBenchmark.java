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
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

/** Compare synchronous record consumption with and without receiver-side copies. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class BatchReceiverBenchmark {
    @Param({"1", "16", "128"}) public int records;
    private byte[] frame;
    private List<CallbackExceptionTracker.Event> events;
    private JsonLineTraceTransport.RecordWriter owned, sliced, slicedBatch;
    private BatchTraceTransport.Session ownedSession, slicedSession, slicedBatchSession;

    @Setup(Level.Trial) public void setup(Blackhole sink) throws Exception {
        events = TraceFixtures.events(records, null, 1);
        JsonLineTraceTransport.SlicedRecordWriter consume = (data, offset, length) -> {
            sink.consume(length);
            sink.consume(data[offset]);
            sink.consume(data[offset + length - 1]);
        };
        owned = BatchTraceTransport.receiver(batch -> {
            for (byte[] record : batch) consume.writeRecord(record);
        }, 65536, 1024);
        sliced = BatchTraceTransport.slicedReceiver(consume, 65536, 1024);
        slicedBatch = BatchTraceTransport.slicedBatchReceiver(batch -> batch.writeRecords(consume), 65536, 1024);
        ownedSession = BatchTraceTransport.newSession(owned);
        slicedSession = BatchTraceTransport.newSession(sliced);
        slicedBatchSession = BatchTraceTransport.newSession(slicedBatch);
        int accepted = BatchTraceTransport.sender(bytes -> frame = bytes, false, 0, 65536, 1024)
                .sendBatch(events);
        if (accepted != records) throw new IllegalStateException("all records must fit");
    }

    @TearDown(Level.Trial) public void close() {
        ownedSession.close();
        slicedSession.close();
        slicedBatchSession.close();
    }

    @Benchmark public void decodeOwned() throws Exception { owned.writeRecord(frame); }
    @Benchmark public void decodeSliced() throws Exception { sliced.writeRecord(frame); }
    @Benchmark public void decodeSlicedBatch() throws Exception { slicedBatch.writeRecord(frame); }
    @Benchmark public int roundTripSlicedBatch() throws Exception { return slicedBatchSession.sendBatch(events); }
    @Benchmark public int roundTripOwned() throws Exception { return ownedSession.sendBatch(events); }
    @Benchmark public int roundTripSliced() throws Exception { return slicedSession.sendBatch(events); }
}
