// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Explicit synchronous framing of bounded JSONL batches over a caller-provided record writer.
 * The writer must return only after the entire frame has been accepted by the next receiver, not
 * merely queued in the sender. No thread, timer, IPC connection, persistence or retry is created.
 * Both endpoints must explicitly opt into this format; it is not a JSONL record or an old protocol.
 */
public final class BatchTraceTransport {
    private static final int MAGIC = 0x4d484231; // MHB1
    private static final int HEADER_BYTES = 8;
    static final int MAX_FRAME_BYTES = 65536;
    static final int MIN_FRAME_BYTES = HEADER_BYTES + 5;
    private static final int MAX_RECORDS = 1024;
    // First frame-buffer allocation; it doubles (bounded by the frame limit) as records are added.
    private static final int INITIAL_FRAME_BYTES = 512;

    private BatchTraceTransport() { }

    /** Called once after the entire frame is validated; normal return accepts the complete batch. */
    public interface BatchWriter {
        void writeBatch(List<byte[]> records) throws Exception;
    }

    /**
     * Encode the largest prefix that fits in a single bounded frame. Call via deliverBatch on a
     * caller-owned worker. A single oversized head fails without sending; it must be handled by
     * the caller. A writer failure may follow an external side effect, so retry may duplicate it.
     * A {@link JsonLineTraceTransport.SlicedRecordWriter} receives the frame as a slice of the
     * sender's private, per-call buffer instead of an exact-length copy; the bytes are identical.
     */
    public static CallbackExceptionTracker.BatchTransport sender(
            JsonLineTraceTransport.RecordWriter writer, boolean includeMessage, int maxFrames,
            int maxFrameBytes, int maxRecords) {
        Objects.requireNonNull(writer, "writer");
        checkBounds(maxFrameBytes, maxRecords);
        if (maxFrames < 0 || maxFrames > 32) throw new IllegalArgumentException("maxFrames must be 0..32");
        JsonLineTraceTransport.SlicedRecordWriter sliced = writer instanceof JsonLineTraceTransport.SlicedRecordWriter
                ? (JsonLineTraceTransport.SlicedRecordWriter) writer : null;
        return events -> {
            Objects.requireNonNull(events, "events");
            JsonLineTraceTransport.Utf8 frame = JsonLineTraceTransport.Utf8.bounded(INITIAL_FRAME_BYTES, maxFrameBytes);
            return sendFrame(events, frame, writer, sliced, includeMessage, maxFrames,
                    maxFrameBytes, maxRecords, false);
        };
    }

    /**
     * Metadata-only session: message excluded, no stack frames collected, 64 KiB frame limit and
     * at most 1024 records per frame. This is an explicit opt-in; no sender default changes.
     */
    public static Session newSession(JsonLineTraceTransport.RecordWriter writer) {
        return newSession(writer, false, 0, MAX_FRAME_BYTES, MAX_RECORDS);
    }

    /**
     * Explicit reusable batch encoder owned by the current thread. It retains only bounded byte
     * storage (less than 68 KiB at the largest frame limit), never input events or Throwables.
     * Close it on its owner thread to release that storage and the writer. No worker is created.
     * Existing {@link #sender} calls remain stateless and independent across threads.
     */
    public static Session newSession(JsonLineTraceTransport.RecordWriter writer, boolean includeMessage,
                                     int maxFrames, int maxFrameBytes, int maxRecords) {
        Objects.requireNonNull(writer, "writer");
        checkBounds(maxFrameBytes, maxRecords);
        if (maxFrames < 0 || maxFrames > 32) throw new IllegalArgumentException("maxFrames must be 0..32");
        return new Session(writer, includeMessage, maxFrames, maxFrameBytes, maxRecords);
    }

    /**
     * Sequential batch encoding with the same bytes and largest accepted prefix as {@link #sender}.
     * A sliced writer borrows this session's buffer only during its call; an ordinary writer always
     * receives an independent exact-length array it may retain. Reentrant or cross-thread use is
     * rejected before the buffer changes. A writer failure is propagated without retry; it can
     * follow external side effects and does not prove the batch was not accepted.
     */
    public static final class Session implements CallbackExceptionTracker.BatchTransport, AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private JsonLineTraceTransport.RecordWriter writer;
        private JsonLineTraceTransport.SlicedRecordWriter sliced;
        private final boolean includeMessage;
        private final int maxFrames;
        private final int maxFrameBytes;
        private final int maxRecords;
        private JsonLineTraceTransport.Utf8 frame;
        private boolean busy;
        private boolean closed;

        private Session(JsonLineTraceTransport.RecordWriter writer, boolean includeMessage,
                        int maxFrames, int maxFrameBytes, int maxRecords) {
            this.writer = writer;
            this.sliced = writer instanceof JsonLineTraceTransport.SlicedRecordWriter
                    ? (JsonLineTraceTransport.SlicedRecordWriter) writer : null;
            this.includeMessage = includeMessage;
            this.maxFrames = maxFrames;
            this.maxFrameBytes = maxFrameBytes;
            this.maxRecords = maxRecords;
        }

        private void checkOwner() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("batch session belongs to another thread");
        }

        @Override public int sendBatch(List<CallbackExceptionTracker.Event> events) throws Exception {
            checkOwner();
            if (closed) throw new IllegalStateException("batch session is closed");
            if (busy) throw new IllegalStateException("batch session is already in use");
            Objects.requireNonNull(events, "events");
            busy = true;
            try {
                if (frame == null) frame = JsonLineTraceTransport.Utf8.bounded(INITIAL_FRAME_BYTES, maxFrameBytes);
                else frame.reset();
                return sendFrame(events, frame, writer, sliced, includeMessage, maxFrames,
                        maxFrameBytes, maxRecords, true);
            } finally {
                busy = false;
            }
        }

        @Override public void close() {
            checkOwner();
            if (busy) throw new IllegalStateException("batch session is already in use");
            closed = true;
            frame = null;
            writer = null;
            sliced = null;
        }
    }

    private static int sendFrame(List<CallbackExceptionTracker.Event> events, JsonLineTraceTransport.Utf8 frame,
            JsonLineTraceTransport.RecordWriter writer, JsonLineTraceTransport.SlicedRecordWriter sliced,
            boolean includeMessage, int maxFrames, int maxFrameBytes, int maxRecords, boolean reusable) throws Exception {
        frame.skip(HEADER_BYTES);
        int count = 0;
        for (CallbackExceptionTracker.Event event : events) {
            if (count == maxRecords || maxFrameBytes - frame.size() < 5) break;
            frame.beginRecord();
            JsonLineTraceTransport.write(frame, event, includeMessage, maxFrames);
            if (!frame.endRecord()) {
                if (count == 0) throw new IllegalArgumentException("trace record does not fit batch frame");
                break;
            }
            count++;
        }
        if (count == 0) throw new IllegalArgumentException("empty batch");
        byte[] buffer = frame.buffer();
        putInt(buffer, 0, MAGIC);
        putInt(buffer, 4, count);
        if (sliced != null) sliced.writeRecord(buffer, 0, frame.size());
        else writer.writeRecord(reusable ? Arrays.copyOf(buffer, frame.size()) : frame.finish());
        return count;
    }

    /**
     * Build the matching receiver for a bounded record channel, e.g. BinderTrace102.receiver.
     * Validation happens before the single batch callback, which should transfer the whole batch
     * to a bounded receiver queue. The callback can have partial side effects before throwing.
     * Its return is not proof of durable storage, uniqueness, peer identity or valid JSON contents.
     * Each input byte is read once (header and length words into a private length table, record
     * bytes into independent arrays), so a later or concurrent change to the caller's array cannot
     * separate validation from the delivered records; the input array itself is not retained.
     */
    public static JsonLineTraceTransport.RecordWriter receiver(BatchWriter writer,
                                                               int maxFrameBytes, int maxRecords) {
        return receiverInternal(writer, maxFrameBytes, maxRecords);
    }

    /**
     * Pair compression decoding and batch parsing on a caller-owned worker. This accepts the same
     * frames and invokes the writer under the same conditions as
     * {@code codec.decodingWriter(receiver(writer, maxFrameBytes, maxRecords))}. The decoder's
     * newly created plaintext stays internal; each record passed to the writer remains an
     * independent byte array. The codec validates the wire frame from a single read of each byte.
     * Normal return is not a durability guarantee.
     */
    public static JsonLineTraceTransport.RecordWriter compressedReceiver(BoundedTraceCompression codec,
            BatchWriter writer, int maxFrameBytes, int maxRecords) {
        JsonLineTraceTransport.RecordWriter receiver = receiverInternal(writer, maxFrameBytes, maxRecords);
        return Objects.requireNonNull(codec, "codec").decodingWriter(receiver);
    }

    /**
     * Session variant of {@link #compressedReceiver}. The session retains its existing owner-thread,
     * availability and close rules; neither this method nor the receiver creates a worker.
     */
    public static JsonLineTraceTransport.RecordWriter compressedSessionReceiver(BoundedTraceCompression.Session session,
            BatchWriter writer, int maxFrameBytes, int maxRecords) {
        JsonLineTraceTransport.RecordWriter receiver = receiverInternal(writer, maxFrameBytes, maxRecords);
        return Objects.requireNonNull(session, "session").decodingWriter(receiver);
    }

    /**
     * Serialized-session variant of {@link #compressedReceiver}. Codec operations may move
     * between threads but overlapping use is rejected; the batch writer runs outside the codec
     * lock and is responsible for its own synchronization and acceptance semantics.
     */
    public static JsonLineTraceTransport.RecordWriter compressedSerializedReceiver(
            BoundedTraceCompression.SerializedSession session, BatchWriter writer, int maxFrameBytes, int maxRecords) {
        JsonLineTraceTransport.RecordWriter receiver = receiverInternal(writer, maxFrameBytes, maxRecords);
        return Objects.requireNonNull(session, "session").decodingWriter(receiver);
    }

    /**
     * Validates an entire batch frame, then visits its records in order as synchronous slices.
     * Keep the input frame unchanged throughout the call. The downstream writer borrows the
     * bytes until it returns; use {@link #receiver} for independently owned records or a
     * single batch callback. A writer failure stops delivery and is propagated to the caller.
     * Records accepted before a failure may already have side effects.
     */
    public static JsonLineTraceTransport.SlicedRecordWriter slicedReceiver(
            JsonLineTraceTransport.SlicedRecordWriter writer, int maxFrameBytes, int maxRecords) {
        Objects.requireNonNull(writer, "writer");
        checkBounds(maxFrameBytes, maxRecords);
        return (incoming, offset, length) -> writeSlices(incoming, offset,
                validateLengths(incoming, offset, length, maxFrameBytes, maxRecords), writer);
    }

    /** A synchronous callback for one validated batch. Do not retain the batch after return. */
    public interface SlicedBatchWriter {
        void writeBatch(SlicedBatch batch) throws Exception;
    }

    /** Validated record boundaries over a frame borrowed for one batch callback. */
    public static final class SlicedBatch {
        private final byte[] frame;
        private final int offset;
        private final int[] lengths;

        private SlicedBatch(byte[] frame, int offset, int[] lengths) {
            this.frame = frame;
            this.offset = offset;
            this.lengths = lengths;
        }

        public int size() { return lengths.length; }
        public int recordLength(int index) { return lengths[index]; }

        /** Visit each record in order without retaining or modifying the borrowed bytes. */
        public void writeRecords(JsonLineTraceTransport.SlicedRecordWriter writer) throws Exception {
            writeSlices(frame, offset, lengths, Objects.requireNonNull(writer, "writer"));
        }
    }

    /**
     * Validate a frame before calling the writer once with a borrowed batch. Keep the frame
     * unchanged until the writer returns. Useful when a sink handles several records with one
     * resource, such as an append stream. Writer failure is propagated without retry.
     */
    public static JsonLineTraceTransport.SlicedRecordWriter slicedBatchReceiver(
            SlicedBatchWriter writer, int maxFrameBytes, int maxRecords) {
        Objects.requireNonNull(writer, "writer");
        checkBounds(maxFrameBytes, maxRecords);
        return (incoming, offset, length) -> writer.writeBatch(new SlicedBatch(incoming, offset,
                validateLengths(incoming, offset, length, maxFrameBytes, maxRecords)));
    }

    private static void writeSlices(byte[] frame, int offset, int[] lengths,
            JsonLineTraceTransport.SlicedRecordWriter writer) throws Exception {
        int position = offset + HEADER_BYTES;
        for (int recordLength : lengths) {
            position += 4;
            writer.writeRecord(frame, position, recordLength);
            position += recordLength;
        }
    }

    private static JsonLineTraceTransport.RecordWriter receiverInternal(BatchWriter writer,
            int maxFrameBytes, int maxRecords) {
        Objects.requireNonNull(writer, "writer");
        checkBounds(maxFrameBytes, maxRecords);
        return incoming -> {
            Objects.requireNonNull(incoming, "frame");
            int[] lengths = validateLengths(incoming, 0, incoming.length, maxFrameBytes, maxRecords);
            List<byte[]> records = new ArrayList<byte[]>(lengths.length);
            int position = HEADER_BYTES;
            for (int length : lengths) {
                position += 4;
                byte[] record = new byte[length];
                System.arraycopy(incoming, position, record, 0, length);
                position += length;
                records.add(record);
            }
            writer.writeBatch(Collections.unmodifiableList(records));
        };
    }

    /** Capture validated length words once before any record is delivered. */
    private static int[] validateLengths(byte[] frame, int offset, int length,
            int maxFrameBytes, int maxRecords) {
        Objects.requireNonNull(frame, "frame");
        if (length < HEADER_BYTES || length > maxFrameBytes || offset < 0 || offset > frame.length - length) {
            throw new IllegalArgumentException("invalid batch frame");
        }
        if (readInt(frame, offset) != MAGIC) throw new IllegalArgumentException("invalid batch frame");
        int count = readInt(frame, offset + 4);
        if (count < 1 || count > maxRecords || count > (length - HEADER_BYTES) / 5) {
            throw new IllegalArgumentException("invalid batch count");
        }
        int[] lengths = new int[count];
        int position = offset + HEADER_BYTES;
        int end = offset + length;
        for (int i = 0; i < count; i++) {
            if (end - position < 4) throw new IllegalArgumentException("truncated batch");
            int recordLength = readInt(frame, position);
            position += 4;
            if (recordLength < 1 || recordLength > end - position) {
                throw new IllegalArgumentException("invalid batch record length");
            }
            lengths[i] = recordLength;
            position += recordLength;
        }
        if (position != end) throw new IllegalArgumentException("trailing batch data");
        return lengths;
    }

    private static void checkBounds(int maxFrameBytes, int maxRecords) {
        if (maxFrameBytes < MIN_FRAME_BYTES || maxFrameBytes > MAX_FRAME_BYTES
                || maxRecords < 1 || maxRecords > MAX_RECORDS) {
            throw new IllegalArgumentException("invalid batch bounds");
        }
    }

    private static int readInt(byte[] bytes, int position) {
        return (bytes[position] & 255) << 24 | (bytes[position + 1] & 255) << 16
                | (bytes[position + 2] & 255) << 8 | bytes[position + 3] & 255;
    }

    private static void putInt(byte[] bytes, int position, int value) {
        bytes[position] = (byte) (value >>> 24);
        bytes[position + 1] = (byte) (value >>> 16);
        bytes[position + 2] = (byte) (value >>> 8);
        bytes[position + 3] = (byte) value;
    }
}
