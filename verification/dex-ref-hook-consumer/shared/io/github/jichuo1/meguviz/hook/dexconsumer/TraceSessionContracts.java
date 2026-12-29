// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dexconsumer;

import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.core.BatchTraceTransport;
import io.github.jichuo1.meguviz.hook.core.CallbackExceptionTracker;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.core.JsonLineTraceTransport;
import io.github.jichuo1.meguviz.hook.dexconsumer.fixture.FixtureTargets;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Actual ART encoder/receiver roundtrip in this VM; no Binder, connection or durable storage. */
final class TraceSessionContracts {
    private TraceSessionContracts() { }
    static String run() throws Throwable {
        CallbackExceptionTracker tracker = new CallbackExceptionTracker("session-contract", 4);
        RuntimeException expected = new IllegalStateException("private-message-not-selected");
        FakeBackend backend = FakeBackend.create();
        HookEnvironment environment = HookEnvironment.create(backend);
        Method target = FixtureTargets.class.getDeclaredMethod("other", int.class);
        List<CallbackExceptionTracker.Event> events = new ArrayList<>();
        try {
            check(environment.install(HookSpec.forMember("session.capture", "independent-consumer", target)
                    .before(tracker.before(invocation -> { throw expected; })).build()).isInstalled(), "capture hook");
            for (int i = 0; i < 2; i++) {
                try { backend.call(target, null, i); throw new AssertionError("callback failure expected"); }
                catch (RuntimeException observed) { check(observed == expected, "original callback exception identity"); }
                events.add(tracker.discardNext());
            }
        } finally { environment.close(); }
        check(events.size() == 2 && events.get(0) != null && events.get(1) != null && tracker.trackingFailureCount() == 0, "captured real SDK events");
        List<CallbackExceptionTracker.Event> one = Collections.singletonList(events.get(0));
        List<byte[]> reference = new ArrayList<>();
        CallbackExceptionTracker.BatchTransport stateless = BatchTraceTransport.sender(reference::add, false, 0, 4096, 8);
        check(stateless.sendBatch(events) == 2 && stateless.sendBatch(one) == 1, "stateless reference");
        List<byte[]> records = new ArrayList<>();
        JsonLineTraceTransport.RecordWriter receiver = BatchTraceTransport.receiver(records::addAll, 4096, 8);
        List<byte[]> owned = new ArrayList<>();
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(bytes -> {
            owned.add(bytes);
            receiver.writeRecord(bytes);
        })) {
            check(session.sendBatch(events) == 2, "ordinary first frame");
            byte[] first = owned.get(0).clone();
            check(session.sendBatch(one) == 1 && Arrays.equals(first, owned.get(0)) && owned.get(0) != owned.get(1), "ordinary writer owns independent frames");
        }
        List<byte[]> slicedCopies = new ArrayList<>();
        int[] identities = new int[2];
        int[] writes = new int[1];
        JsonLineTraceTransport.SlicedRecordWriter sliced = (buffer, offset, length) -> {
            identities[writes[0]++] = System.identityHashCode(buffer);
            byte[] copy = Arrays.copyOfRange(buffer, offset, offset + length);
            slicedCopies.add(copy);
            receiver.writeRecord(copy);
        };
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(sliced, false, 0, 4096, 8)) {
            check(session.sendBatch(events) == 2 && session.sendBatch(one) == 1, "sliced frames");
        }
        check(identities[0] == identities[1] && records.size() == 6, "bounded slice reuse and receiver records");
        for (int i = 0; i < 2; i++) check(Arrays.equals(reference.get(i), owned.get(i))
                && Arrays.equals(reference.get(i), slicedCopies.get(i)), "same wire bytes");
        for (byte[] record : records) {
            String json = new String(record, StandardCharsets.UTF_8);
            check(!json.contains("private-message-not-selected") && json.contains("\"framesCollected\":false"), "metadata-only default shape");
        }
        List<byte[]> retainedSlices = new ArrayList<>();
        JsonLineTraceTransport.SlicedRecordWriter slicedReceiver = BatchTraceTransport.slicedReceiver(
                (buffer, offset, length) -> retainedSlices.add(Arrays.copyOfRange(buffer, offset, offset + length)),
                4096, 8);
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(slicedReceiver)) {
            check(session.sendBatch(one) == 1, "direct Session/slicedReceiver accepted record");
        }
        check(retainedSlices.size() == 1 && Arrays.equals(records.get(0), retainedSlices.get(0)),
                "caller-owned record copy survives Session close");
        return "{\"sameVmOnly\":true,\"ordinaryOwnedFrames\":2,\"slicedFrames\":2,\"decodedRecords\":6,"
                + "\"wireMatchesStateless\":true,\"directSlicedReceiverRecords\":1}";
    }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
