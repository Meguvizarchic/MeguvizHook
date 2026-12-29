// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.backend.libxposed102;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import io.github.jichuo1.meguviz.hook.core.JsonLineTraceTransport;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Protocol checks of the Binder record uplink against the in-memory android.os stand-ins in this
 * source set. Real Binder identity, Parcel parsing and IPC still need a device test.
 */
public final class BinderTrace102Test {
    private static final String DESCRIPTOR = "io.github.jichuo1.meguviz.hook.trace.record.v2";
    private static final String NAME = "trace.jsonl";
    private static final int MAX = 16;
    private static final int UID = 10123;
    private static final byte[] RECORD = {1, 2, 3, 4, 5};

    private final List<byte[]> written = new ArrayList<byte[]>();
    private final JsonLineTraceTransport.RecordWriter collector = record -> written.add(record.clone());

    @Before public void setUp() {
        Binder.testCallingUid = UID;
        Parcel.live = 0;
    }

    @After public void tearDown() { Binder.testCallingUid = 0; }

    @Test public void senderDeliversExactBytesToEveryReceiverKind() throws Exception {
        JsonLineTraceTransport.SlicedRecordWriter sliced = slices((buffer, offset, length) ->
                written.add(Arrays.copyOfRange(buffer, offset, offset + length)));
        for (IBinder endpoint : new IBinder[]{
                BinderTrace102.receiver(NAME, MAX, uid -> uid == UID, collector),
                BinderTrace102.slicedReceiver(NAME, MAX, uid -> uid == UID, sliced),
                BinderTrace102.slicedReceiverForFrameSizes(NAME, MAX, uid -> uid == UID, sliced, 5, 8)}) {
            written.clear();
            JsonLineTraceTransport.SlicedRecordWriter sender =
                    (JsonLineTraceTransport.SlicedRecordWriter) BinderTrace102.sender(endpoint, NAME, MAX);
            sender.writeRecord(RECORD);
            sender.writeRecord(new byte[]{9, 1, 2, 3, 4, 5, 9}, 1, 5);
            sender.writeRecord(new byte[MAX]);
            assertEquals(3, written.size());
            assertArrayEquals(RECORD, written.get(0));
            assertArrayEquals(RECORD, written.get(1));
            assertArrayEquals(new byte[MAX], written.get(2));
        }
        assertEquals("every parcel is recycled", 0, Parcel.live);
    }

    @Test public void callerIsAuthorizedBeforeThePayloadIsRead() throws Exception {
        int[] asked = {0};
        assertRejectedUnread(BinderTrace102.receiver(NAME, MAX, uid -> { asked[0]++; return false; }, collector));
        assertEquals(1, asked[0]);
        assertRejectedUnread(BinderTrace102.receiver(NAME, MAX,
                uid -> { throw new IllegalStateException("policy unavailable"); }, collector));
        Binder.testCallingUid = -1;
        assertRejectedUnread(BinderTrace102.receiver(NAME, MAX, uid -> { asked[0]++; return true; }, collector));
        assertEquals("an unknown uid never reaches the policy", 1, asked[0]);
    }

    @Test public void unsupportedTransactionsAreDeclinedWithoutAskingThePolicy() throws Exception {
        IBinder endpoint = BinderTrace102.receiver(NAME, MAX, uid -> { throw new AssertionError(); }, collector);
        assertFalse(endpoint.transact(IBinder.FIRST_CALL_TRANSACTION + 1, valid(), Parcel.obtain(), 0));
        assertFalse(endpoint.transact(IBinder.FIRST_CALL_TRANSACTION, valid(), Parcel.obtain(), IBinder.FLAG_ONEWAY));
        assertFalse(endpoint.transact(IBinder.FIRST_CALL_TRANSACTION, valid(), null, 0));
        assertTrue(written.isEmpty());
    }

    @Test public void malformedFramesNeverReachTheWriter() throws Exception {
        IBinder endpoint = BinderTrace102.receiver(NAME, MAX, uid -> true, collector);
        byte[] print = fingerprint(NAME);
        assertThrows(SecurityException.class, () -> submit(endpoint, frame("other", 2, print, 5, 5, 8)));
        assertInvalid(endpoint, frame(DESCRIPTOR, 1, print, 5, 5, 8));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, fingerprint("other.jsonl"), 5, 5, 8));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, 0, 0, 0));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, -1, -1, 0));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, MAX + 1, MAX + 1, MAX + 4));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, 5, 6, 8));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, 5, Integer.MAX_VALUE, 8));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, 5, 5, 4));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, 5, 5, 12));
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, print, 5, 5, MAX + 2048));

        Parcel noFingerprint = Parcel.obtain();
        noFingerprint.writeInterfaceToken(DESCRIPTOR);
        noFingerprint.writeInt(2);
        assertInvalid(endpoint, noFingerprint);
        Parcel noLength = Parcel.obtain();
        noLength.writeInterfaceToken(DESCRIPTOR);
        noLength.writeInt(2);
        noLength.writeByteArray(print);
        assertInvalid(endpoint, noLength);
        noLength.writeInt(5);
        assertInvalid(endpoint, noLength);

        assertTrue(written.isEmpty());
        assertTrue(submit(endpoint, valid()));
        assertEquals(1, written.size());
    }

    @Test public void frameBufferSurvivesWriterFailureAndMalformedFrames() throws Exception {
        List<byte[]> buffers = new ArrayList<byte[]>();
        IllegalStateException broken = new IllegalStateException("writer failed");
        IBinder endpoint = BinderTrace102.slicedReceiver(NAME, MAX, uid -> true, slices((buffer, offset, length) -> {
            buffers.add(buffer);
            if (buffers.size() == 2) throw broken;
        }));
        assertTrue(submit(endpoint, valid()));
        RemoteException failure = assertThrows(RemoteException.class, () -> submit(endpoint, valid()));
        assertSame(broken, failure.getCause());
        assertInvalid(endpoint, frame(DESCRIPTOR, 2, fingerprint(NAME), 5, 5, 12));
        assertTrue(submit(endpoint, valid()));
        assertEquals(3, buffers.size());
        assertSame(buffers.get(0), buffers.get(1));
        assertSame("the slot is refilled after a writer failure", buffers.get(0), buffers.get(2));
    }

    @Test public void nestedTransactionsBorrowIndependentBuffers() throws Exception {
        List<byte[]> buffers = new ArrayList<byte[]>();
        IBinder[] endpoint = new IBinder[1];
        endpoint[0] = BinderTrace102.slicedReceiver(NAME, MAX, uid -> true, slices((buffer, offset, length) -> {
            buffers.add(buffer);
            if (buffers.size() == 1) {
                assertTrue(submit(endpoint[0], valid()));
                assertArrayEquals("the outer frame is intact", RECORD, buffer);
            }
        }));
        assertTrue(submit(endpoint[0], valid()));
        assertEquals(2, buffers.size());
        assertNotSame(buffers.get(0), buffers.get(1));
    }

    @Test public void fatalErrorsKeepTheirIdentity() {
        VirtualMachineError fatal = new InternalError("simulated");
        IBinder writerFails = BinderTrace102.receiver(NAME, MAX, uid -> true, record -> { throw fatal; });
        assertSame(fatal, assertThrows(InternalError.class, () -> submit(writerFails, valid())));
        IBinder policyFails = BinderTrace102.receiver(NAME, MAX, uid -> { throw fatal; }, collector);
        assertSame(fatal, assertThrows(InternalError.class, () -> submit(policyFails, valid())));
    }

    @Test public void senderRejectsDeclinedOrInvalidAcknowledgements() {
        assertSendFails(new Reply() { @Override boolean answer(Parcel reply) { return false; } });
        assertSendFails(new Reply() { @Override boolean answer(Parcel reply) { return true; } });
        assertSendFails(new Reply() {
            @Override boolean answer(Parcel reply) {
                reply.writeNoException();
                reply.writeInt(2);
                return true;
            }
        });
        assertSendFails(new Reply() {
            @Override boolean answer(Parcel reply) {
                reply.writeNoException();
                reply.writeInt(1);
                reply.writeInt(0);
                return true;
            }
        });
        assertSendFails(new Reply() {
            @Override boolean answer(Parcel reply) {
                reply.writeRaw(new byte[2048], 0, 2048);
                return true;
            }
        });
        assertEquals("failed sends recycle both parcels", 0, Parcel.live);
    }

    private abstract static class Reply extends Binder {
        abstract boolean answer(Parcel reply);
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) { return answer(reply); }
    }

    private static void assertSendFails(IBinder endpoint) {
        assertThrows(RemoteException.class, () -> BinderTrace102.sender(endpoint, NAME, MAX).writeRecord(RECORD));
    }

    private void assertRejectedUnread(IBinder endpoint) throws Exception {
        Parcel data = valid();
        assertFalse(submit(endpoint, data));
        assertEquals("payload must stay unread", 0, data.reads);
        assertTrue(written.isEmpty());
    }

    private static void assertInvalid(IBinder endpoint, Parcel data) {
        assertThrows(IllegalArgumentException.class, () -> submit(endpoint, data));
    }

    private static boolean submit(IBinder endpoint, Parcel data) throws RemoteException {
        return endpoint.transact(IBinder.FIRST_CALL_TRANSACTION, data, Parcel.obtain(), 0);
    }

    private static byte[] fingerprint(String name) { return new TraceRecordPolicy102(name, MAX).fingerprint(); }

    private static Parcel valid() { return frame(DESCRIPTOR, 2, fingerprint(NAME), 5, 5, 8); }

    private static Parcel frame(String descriptor, int version, byte[] print, int declared, int encoded, int bodyBytes) {
        Parcel data = Parcel.obtain();
        data.writeInterfaceToken(descriptor);
        data.writeInt(version);
        data.writeByteArray(print);
        data.writeInt(declared);
        data.writeInt(encoded);
        data.writeRaw(Arrays.copyOf(RECORD, bodyBytes), 0, bodyBytes);
        return data;
    }

    private interface Slice { void accept(byte[] buffer, int offset, int length) throws Exception; }

    private static JsonLineTraceTransport.SlicedRecordWriter slices(Slice body) {
        return new JsonLineTraceTransport.SlicedRecordWriter() {
            @Override public void writeRecord(byte[] record) { throw new AssertionError("whole-array path"); }
            @Override public void writeRecord(byte[] buffer, int offset, int length) throws Exception {
                body.accept(buffer, offset, length);
            }
        };
    }
}
