// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.api.HookId;
import io.github.jichuo1.meguviz.hook.api.HookInvocation;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Differential wire/ownership checks for the explicitly reused bounded encoder. */
public final class BatchTraceSessionTest {
    private static CallbackExceptionTracker.Event event(String source, String message) throws Exception {
        RuntimeException failure = new RuntimeException(message);
        failure.setStackTrace(new StackTraceElement[] {
                new StackTraceElement("example.Owner", "work", "Owner.java", 7),
                new StackTraceElement("example.More", "step", null, -1) });
        Constructor<CallbackExceptionTracker.Event> constructor = CallbackExceptionTracker.Event.class.getDeclaredConstructor(
                String.class, HookId.class, long.class, CallbackExceptionTracker.Stage.class, Throwable.class);
        constructor.setAccessible(true);
        return constructor.newInstance(source, HookId.of("session.fixture"), 9L,
                CallbackExceptionTracker.Stage.BEFORE, failure);
    }

    private static JsonLineTraceTransport.Utf8 frame(BatchTraceTransport.Session session) throws Exception {
        Field field = BatchTraceTransport.Session.class.getDeclaredField("frame");
        field.setAccessible(true);
        return (JsonLineTraceTransport.Utf8) field.get(session);
    }

    @Test public void slicedReceiverValidatesWholeFrameAndReadsOnlyItsSelectedRange() throws Exception {
        List<CallbackExceptionTracker.Event> events = Arrays.asList(event("one", "中文"), event("two", "other"));
        List<byte[]> frames = new ArrayList<>();
        BatchTraceTransport.sender(frames::add, true, 0, 4096, 8).sendBatch(events);
        byte[] frame = frames.get(0);
        List<byte[]> expected = new ArrayList<>();
        BatchTraceTransport.receiver(expected::addAll, 4096, 8).writeRecord(frame);
        byte[] padded = new byte[frame.length + 9];
        System.arraycopy(frame, 0, padded, 4, frame.length);
        List<byte[]> actual = new ArrayList<>();
        JsonLineTraceTransport.SlicedRecordWriter receiver = BatchTraceTransport.slicedReceiver((bytes, offset, length) -> {
            assertSame(padded, bytes);
            actual.add(Arrays.copyOfRange(bytes, offset, offset + length));
        }, 4096, 8);
        assertThrows(IllegalArgumentException.class, () -> receiver.writeRecord(padded, 4, frame.length - 1));
        assertTrue(actual.isEmpty());
        receiver.writeRecord(padded, 4, frame.length);
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) assertArrayEquals(expected.get(i), actual.get(i));
    }

    @Test public void simpleSessionDefaultsToMetadataWithoutMessagesOrFrames() throws Exception {
        List<CallbackExceptionTracker.Event> events = Collections.singletonList(event("default", "private message"));
        List<byte[]> actual = new ArrayList<>();
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(actual::add)) {
            assertEquals(1, session.sendBatch(events));
        }
        List<byte[]> expected = new ArrayList<>();
        BatchTraceTransport.sender(expected::add, false, 0, 65536, 1024).sendBatch(events);
        assertArrayEquals(expected.get(0), actual.get(0));
        String text = new String(actual.get(0), java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(text.contains("private message"));
        assertTrue(text.contains("\"frames\":[],\"framesCollected\":false"));
    }

    @Test public void repeatedBatchesMatchStatelessBytesAndLargestPrefix() throws Exception {
        List<CallbackExceptionTracker.Event> events = Arrays.asList(
                event("ascii", "short"), event("中文-source", "quote\" slash\\ line\n \ud83d\ude03"),
                event("later", "m".repeat(512)), event("last", "done"));
        for (int bytes : new int[] {512, 1024, 4096, 65536}) {
            for (int records : new int[] {1, 3, 32}) {
                List<byte[]> expected = new ArrayList<>();
                List<byte[]> actual = new ArrayList<>();
                CallbackExceptionTracker.BatchTransport ordinary = BatchTraceTransport.sender(
                        expected::add, true, 2, bytes, records);
                JsonLineTraceTransport.SlicedRecordWriter sliced = (buffer, offset, length) ->
                        actual.add(Arrays.copyOfRange(buffer, offset, offset + length));
                try (BatchTraceTransport.Session reused = BatchTraceTransport.newSession(sliced, true, 2, bytes, records)) {
                    int accepted = ordinary.sendBatch(events);
                    for (int iteration = 0; iteration < 4; iteration++) {
                        assertEquals(accepted, reused.sendBatch(events));
                        assertArrayEquals(expected.get(0), actual.get(iteration));
                        // A smaller later batch must not expose bytes from the previous frame.
                        List<CallbackExceptionTracker.Event> tail = Collections.singletonList(events.get(0));
                        assertEquals(1, ordinary.sendBatch(tail));
                        assertEquals(1, reused.sendBatch(tail));
                        assertArrayEquals(expected.get(expected.size() - 1), actual.get(actual.size() - 1));
                        actual.remove(actual.size() - 1);
                    }
                }
            }
        }
    }

    @Test public void ordinaryWriterOwnsExactFitArraysAcrossLaterBatchesAndClose() throws Exception {
        List<CallbackExceptionTracker.Event> one = Collections.singletonList(event("first", "unused"));
        List<byte[]> baseline = new ArrayList<>();
        BatchTraceTransport.sender(baseline::add, false, 0, 4096, 1).sendBatch(one);
        int exactSize = baseline.get(0).length;
        List<byte[]> retained = new ArrayList<>();
        BatchTraceTransport.Session session = BatchTraceTransport.newSession(retained::add, false, 0, exactSize, 1);
        try {
            assertEquals(1, session.sendBatch(one));
            assertEquals(exactSize, retained.get(0).length);
            assertEquals(exactSize, frame(session).buffer().length);
            assertNotSame(frame(session).buffer(), retained.get(0));
            byte[] before = retained.get(0).clone();
            assertEquals(1, session.sendBatch(Collections.singletonList(event("other", "unused"))));
            assertArrayEquals(before, retained.get(0));
            assertNotSame(retained.get(0), retained.get(1));
        } finally { session.close(); }
        assertArrayEquals(baseline.get(0), retained.get(0));
        assertNull(frame(session));
    }

    @Test public void slicedWriterReusesBoundedStorageAndCloseReleasesIt() throws Exception {
        AtomicReference<byte[]> borrowed = new AtomicReference<>();
        JsonLineTraceTransport.SlicedRecordWriter writer = (buffer, offset, length) -> {
            assertEquals(0, offset);
            assertTrue(length > 8);
            if (borrowed.get() != null) assertSame(borrowed.get(), buffer);
            borrowed.set(buffer);
        };
        BatchTraceTransport.Session session = BatchTraceTransport.newSession(writer, true, 2, 4096, 16);
        List<CallbackExceptionTracker.Event> events = Collections.nCopies(8, event("reused", "payload"));
        session.sendBatch(events);
        session.sendBatch(events);
        assertTrue(frame(session).buffer().length <= 4096 + JsonLineTraceTransport.MAX_RESERVATION + 64);
        session.close();
        session.close();
        assertNull(frame(session));
        Field writerField = BatchTraceTransport.Session.class.getDeclaredField("writer");
        writerField.setAccessible(true);
        assertNull(writerField.get(session));
        assertThrows(IllegalStateException.class, () -> session.sendBatch(events));
    }

    @Test public void writerFailureIsNotRetriedAndNextExplicitCallStartsAFreshFrame() throws Exception {
        IOException unknown = new IOException("receiver outcome unknown");
        AtomicInteger writes = new AtomicInteger();
        List<byte[]> accepted = new ArrayList<>();
        JsonLineTraceTransport.RecordWriter writer = bytes -> {
            if (writes.getAndIncrement() == 0) throw unknown;
            accepted.add(bytes);
        };
        List<CallbackExceptionTracker.Event> events = Collections.singletonList(event("failure", "payload"));
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(writer, true, 2, 4096, 8)) {
            assertSame(unknown, assertThrows(IOException.class, () -> session.sendBatch(events)));
            assertEquals(1, writes.get());
            assertEquals(1, session.sendBatch(events));
        }
        List<byte[]> baseline = new ArrayList<>();
        BatchTraceTransport.sender(baseline::add, true, 2, 4096, 8).sendBatch(events);
        assertArrayEquals(baseline.get(0), accepted.get(0));
    }

    @Test public void encodingAndOversizedHeadFailuresDoNotPoisonTheNextFrame() throws Exception {
        List<byte[]> output = new ArrayList<>();
        CallbackExceptionTracker.Event small = event("small", "ok");
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(output::add, true, 0, 512, 8)) {
            assertThrows(NullPointerException.class, () -> session.sendBatch(Arrays.asList(small, null)));
            assertThrows(IllegalArgumentException.class, () -> session.sendBatch(
                    Collections.singletonList(event("large", "中".repeat(512)))));
            assertTrue(output.isEmpty());
            assertEquals(1, session.sendBatch(Collections.singletonList(small)));
        }
        List<byte[]> expected = new ArrayList<>();
        BatchTraceTransport.sender(expected::add, true, 0, 512, 8).sendBatch(Collections.singletonList(small));
        assertArrayEquals(expected.get(0), output.get(0));
    }

    @Test public void realTrackerRetainsUnknownBatchAndRemovesOnlyConfirmedPrefix() throws Throwable {
        CallbackExceptionTracker tracker = new CallbackExceptionTracker("session.queue", 4);
        HookInvocation invocation = (HookInvocation) Proxy.newProxyInstance(HookInvocation.class.getClassLoader(),
                new Class<?>[] { HookInvocation.class }, (proxy, method, arguments) -> {
                    if (method.getName().equals("id")) return HookId.of("session.queue");
                    if (method.getName().equals("generation")) return 9L;
                    throw new UnsupportedOperationException(method.getName());
                });
        RuntimeException first = new RuntimeException("one");
        RuntimeException second = new RuntimeException("two");
        assertSame(first, assertThrows(RuntimeException.class,
                () -> tracker.before(call -> { throw first; }).before(invocation)));
        CallbackExceptionTracker.Event head = tracker.peekNext();
        assertSame(second, assertThrows(RuntimeException.class,
                () -> tracker.before(call -> { throw second; }).before(invocation)));
        List<byte[]> baseline = new ArrayList<>();
        BatchTraceTransport.sender(baseline::add, false, 0, 4096, 1).sendBatch(Collections.singletonList(head));
        AtomicInteger writes = new AtomicInteger();
        IOException unknown = new IOException("external side effect may have occurred");
        JsonLineTraceTransport.RecordWriter writer = bytes -> {
            if (writes.getAndIncrement() == 0) throw unknown;
        };
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(writer, false, 0, baseline.get(0).length, 8)) {
            assertSame(unknown, assertThrows(IOException.class, () -> tracker.deliverBatch(session, 2)));
            assertEquals(1, writes.get());
            assertEquals(2, tracker.pendingCount());
            assertSame(head, tracker.peekNext());
            // This explicit retry is the test caller's decision, never an automatic sender retry.
            assertEquals(1, tracker.deliverBatch(session, 2));
            assertEquals(1, tracker.pendingCount());
            assertSame(second, tracker.peekNext().failure());
            assertEquals(1, tracker.deliverBatch(session, 2));
            assertEquals(0, tracker.pendingCount());
            assertEquals(3, writes.get());
        }
    }

    @Test public void reentryCloseAndForeignThreadAreRejectedWithoutChangingOuterFrame() throws Exception {
        BatchTraceTransport.Session[] holder = new BatchTraceTransport.Session[1];
        List<CallbackExceptionTracker.Event> events = Collections.singletonList(event("outer", "payload"));
        List<byte[]> output = new ArrayList<>();
        JsonLineTraceTransport.SlicedRecordWriter writer = (buffer, offset, length) -> {
            byte[] before = Arrays.copyOfRange(buffer, offset, offset + length);
            assertThrows(IllegalStateException.class, () -> holder[0].sendBatch(events));
            assertThrows(IllegalStateException.class, holder[0]::close);
            assertArrayEquals(before, Arrays.copyOfRange(buffer, offset, offset + length));
            output.add(before);
        };
        holder[0] = BatchTraceTransport.newSession(writer, true, 2, 4096, 8);
        try {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread foreign = new Thread(() -> {
                try { holder[0].sendBatch(events); }
                catch (Throwable problem) { failure.set(problem); }
            });
            foreign.start();
            foreign.join(5000);
            assertFalse(foreign.isAlive());
            assertTrue(failure.get() instanceof IllegalStateException);
            assertTrue(output.isEmpty());
            assertEquals(1, holder[0].sendBatch(events));
            List<byte[]> expected = new ArrayList<>();
            BatchTraceTransport.sender(expected::add, true, 2, 4096, 8).sendBatch(events);
            assertArrayEquals(expected.get(0), output.get(0));
        } finally { holder[0].close(); }
    }
}
