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
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Optional record uplink over an already connected Binder. No component, manifest entry, service
 * discovery, threads, retry or file is created. Invoke the synchronous sender only on a caller-owned
 * background worker; it can block and is never suitable for a hook callback or application UI.
 *
 * <p>Each accepted transaction consults the authorizer with Binder's current calling UID before
 * decoding the payload. Local calls or nested Binder contexts may inherit a surrounding calling
 * identity; the publisher must account for this. UID validation identifies an app/user, not this
 * SDK: any code sharing that UID can send records.
 * In local calls and nested Binder transactions, getCallingUid reflects the current thread's
 * Binder calling context; it is not an independent proof of a remote SDK sender.
 * A caller must provide a fail-closed authorization policy appropriate for its own module.
 * Every received record is untrusted bytes: the receiver's writer must validate its format and
 * enforce rate, storage, concurrency, privacy and lifecycle limits before any persistence.
 *
 * <p>A normal return means only that the supplied RecordWriter returned normally. A rejected,
 * failed or interrupted transaction can have completed its side effect, including a partial write;
 * neither delivery nor persistence nor uniqueness is implied. No automatic retry is performed.
 * Protocol v2 sends a fixed SHA-256 fingerprint of the channel name's UTF-16 big-endian code units,
 * then the declared record length and Parcel byte array. The fingerprint checks only channel
 * agreement, never authorization. Both encoded length and exact four-byte-padded remainder are
 * checked before obtaining storage for the received record.
 */
public final class BinderTrace102 {
    private static final String DESCRIPTOR = "io.github.jichuo1.meguviz.hook.trace.record.v2";
    private static final int SUBMIT = IBinder.FIRST_CALL_TRANSACTION;
    private static final int VERSION = 2;

    private BinderTrace102() { }

    /** Must return false when UID identity or policy cannot be determined. */
    public interface UidAuthorizer {
        boolean isAllowed(int callingUid);
    }

    /**
     * Synchronous sender to a Binder supplied by the caller; no connection is established here.
     * The returned writer is also a {@link JsonLineTraceTransport.SlicedRecordWriter}: batch and
     * JSONL senders can hand it their encoding buffer, which is written with
     * {@code Parcel.writeByteArray(buffer, offset, length)}. In AOSP the whole-array overload
     * delegates to that one with offset 0, so the Parcel layout is the same as for a copy.
     */
    public static JsonLineTraceTransport.RecordWriter sender(IBinder endpoint, String name, int maxRecordBytes) {
        Objects.requireNonNull(endpoint, "endpoint");
        return new Sender(endpoint, new TraceRecordPolicy102(name, maxRecordBytes));
    }

    private static final class Sender implements JsonLineTraceTransport.SlicedRecordWriter {
        private final IBinder endpoint;
        private final TraceRecordPolicy102 policy;
        private final byte[] fingerprint;

        Sender(IBinder endpoint, TraceRecordPolicy102 policy) {
            this.endpoint = endpoint;
            this.policy = policy;
            this.fingerprint = policy.fingerprint();
        }

        @Override
        public void writeRecord(byte[] record) throws RemoteException {
            Objects.requireNonNull(record, "record");
            policy.checkLength(record.length);
            transact(record, 0, record.length);
        }

        @Override
        public void writeRecord(byte[] buffer, int offset, int length) throws RemoteException {
            Objects.requireNonNull(buffer, "record");
            if (offset < 0 || length < 0 || offset > buffer.length - length) {
                throw new IndexOutOfBoundsException("record slice outside the buffer");
            }
            policy.checkLength(length);
            transact(buffer, offset, length);
        }

        private void transact(byte[] bytes, int offset, int length) throws RemoteException {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(VERSION);
                data.writeByteArray(fingerprint);
                // Explicit outer length is checked before the receiver allocates its array;
                // readByteArray also checks the inner length written by writeByteArray.
                data.writeInt(length);
                data.writeByteArray(bytes, offset, length);
                if (!endpoint.transact(SUBMIT, data, reply, 0)) {
                    throw new RemoteException("trace transaction rejected or unavailable; outcome unknown");
                }
                if (reply.dataSize() > TraceRecordPolicy102.PARCEL_OVERHEAD_BYTES) {
                    throw new RemoteException("oversized trace acknowledgement; outcome unknown");
                }
                reply.readException();
                if (reply.readInt() != 1 || reply.dataAvail() != 0) {
                    throw new RemoteException("invalid trace acknowledgement; outcome unknown");
                }
            } finally {
                reply.recycle();
                data.recycle();
            }
        }
    }

    /**
     * Creates an endpoint to be published by a caller-owned component. The writer is called on a
     * Binder thread and should only accept into a bounded queue; it must not block on file I/O.
     * Endpoint publication, endpoint identity and consent are the caller's responsibility. Local
     * JVM stub tests do not exercise Android Binder identity, parcel parsing or IPC; those require
     * a separately qualified Android runtime test.
     */
    public static IBinder receiver(String name, int maxRecordBytes, UidAuthorizer authorizer,
                                   JsonLineTraceTransport.RecordWriter writer) {
        TraceRecordPolicy102 policy = new TraceRecordPolicy102(name, maxRecordBytes);
        Objects.requireNonNull(authorizer, "authorizer");
        Objects.requireNonNull(writer, "writer");
        return createReceiver(policy, authorizer, writer, null, 0, 0);
    }

    /**
     * Creates an endpoint with one reusable exact-size frame slot. The writer reads the slice
     * synchronously, treats it as read-only, and copies, before returning, any bytes it needs later.
     * Each simultaneous or nested call has an independent frame until its writer returns or
     * throws. An idle endpoint can retain the last frame's bytes in one bounded array.
     *
     * <p>The Binder wire, UID policy, acknowledgement and failure contract are the same as
     * {@link #receiver}. A writer can have side effects before throwing, and the transaction
     * is never retried by this endpoint.</p>
     */
    public static IBinder slicedReceiver(String name, int maxRecordBytes, UidAuthorizer authorizer,
                                         JsonLineTraceTransport.SlicedRecordWriter writer) {
        TraceRecordPolicy102 policy = new TraceRecordPolicy102(name, maxRecordBytes);
        Objects.requireNonNull(authorizer, "authorizer");
        Objects.requireNonNull(writer, "writer");
        return createReceiver(policy, authorizer, null, writer, 0, 0);
    }

    /**
     * Reuses storage for one or two distinct, positive frame lengths within maxRecordBytes.
     * A configured length has a dedicated slot, populated on its first completed borrow.
     * Other lengths use temporary arrays. Each configured slot can retain one idle frame.
     *
     * <p>As with {@link #slicedReceiver}, the writer reads the slice synchronously, treats it
     * as read-only, and copies any bytes it needs later before returning. A transaction keeps
     * its own borrowed array through a normal or exceptional writer exit.</p>
     */
    public static IBinder slicedReceiverForFrameSizes(String name, int maxRecordBytes, UidAuthorizer authorizer,
                                                       JsonLineTraceTransport.SlicedRecordWriter writer,
                                                       int... reusableFrameBytes) {
        TraceRecordPolicy102 policy = new TraceRecordPolicy102(name, maxRecordBytes);
        Objects.requireNonNull(authorizer, "authorizer");
        Objects.requireNonNull(writer, "writer");
        Objects.requireNonNull(reusableFrameBytes, "reusableFrameBytes");
        int count = reusableFrameBytes.length;
        if (count < 1 || count > 2) throw new IllegalArgumentException("configure one or two reusable frame lengths");
        int first = reusableFrameBytes[0];
        policy.checkLength(first);
        int second = 0;
        if (count == 2) {
            second = reusableFrameBytes[1];
            policy.checkLength(second);
            if (first == second) throw new IllegalArgumentException("reusable frame lengths must be distinct");
        }
        return createReceiver(policy, authorizer, null, writer, first, second);
    }

    private static IBinder createReceiver(TraceRecordPolicy102 policy, UidAuthorizer authorizer,
                                          JsonLineTraceTransport.RecordWriter owned,
                                          JsonLineTraceTransport.SlicedRecordWriter sliced,
                                          int firstFrameBytes, int secondFrameBytes) {
        AtomicReference<byte[]> spare = sliced == null ? null : new AtomicReference<>();
        AtomicReference<byte[]> secondSpare = secondFrameBytes == 0 ? null : new AtomicReference<>();
        return new Binder() {
            @Override
            @SuppressWarnings("removal")
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                if (code != SUBMIT || (flags & IBinder.FLAG_ONEWAY) != 0 || reply == null) return false;
                int uid = Binder.getCallingUid();
                if (uid < 0) return false;
                try {
                    if (!authorizer.isAllowed(uid)) return false;
                } catch (Throwable failure) {
                    if (failure instanceof VirtualMachineError) throw (VirtualMachineError) failure;
                    if (failure instanceof ThreadDeath) throw (ThreadDeath) failure;
                    return false;
                }
                policy.checkParcelSize(data.dataSize());
                data.enforceInterface(DESCRIPTOR);
                if (data.readInt() != VERSION) throw new IllegalArgumentException("unsupported trace protocol");
                // Fixed-size fingerprint is not an authentication token; UID policy is mandatory.
                if (data.dataAvail() < 36) throw new IllegalArgumentException("missing trace fingerprint");
                byte[] fingerprint = new byte[32];
                data.readByteArray(fingerprint);
                policy.checkFingerprint(fingerprint);
                if (data.dataAvail() < 4) throw new IllegalArgumentException("missing trace length");
                int length = data.readInt();
                policy.checkLength(length);
                if (data.dataAvail() < 4) throw new IllegalArgumentException("missing encoded trace length");
                int encodedPosition = data.dataPosition();
                int encoded = data.readInt();
                policy.checkEncodedArray(length, encoded, data.dataAvail());
                data.setDataPosition(encodedPosition);
                AtomicReference<byte[]> slot;
                if (firstFrameBytes == 0 || length == firstFrameBytes) {
                    slot = spare;
                } else {
                    slot = length == secondFrameBytes ? secondSpare : null;
                }
                byte[] available = slot == null ? null : slot.getAndSet(null);
                byte[] record = available != null && available.length == length ? available : new byte[length];
                boolean decoded = false;
                try {
                    data.readByteArray(record);
                    decoded = true;
                    if (data.dataAvail() != 0) throw new IllegalArgumentException("trailing trace payload");
                    try {
                        if (sliced == null) owned.writeRecord(record);
                        else sliced.writeRecord(record, 0, length);
                    } catch (Throwable failure) {
                        if (failure instanceof VirtualMachineError) throw (VirtualMachineError) failure;
                        if (failure instanceof ThreadDeath) throw (ThreadDeath) failure;
                        RemoteException remote = new RemoteException("trace writer failed; side effects unknown");
                        remote.initCause(failure);
                        throw remote;
                    }
                    reply.writeNoException();
                    reply.writeInt(1);
                    return true;
                } finally {
                    if (slot != null && decoded) slot.compareAndSet(null, record);
                }
            }
        };
    }
}
