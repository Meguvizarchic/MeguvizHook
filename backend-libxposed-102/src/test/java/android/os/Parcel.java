// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package android.os;

import java.util.Arrays;

/**
 * Host-test stand-in covering only the calls BinderTrace102 makes: little-endian words, byte
 * arrays as a length word plus four-byte padding, and zero for an integer read past the end.
 * It models the layout for tests; it is not evidence about a device's Parcel.
 */
public final class Parcel {
    /** Obtained but not yet recycled parcels. */
    public static int live;
    /** Number of payload reads, including the interface check. */
    public int reads;

    private byte[] bytes = new byte[64];
    private int size;
    private int position;
    private boolean recycled;

    private Parcel() { }

    public static Parcel obtain() {
        live++;
        return new Parcel();
    }

    public void recycle() {
        if (recycled) throw new IllegalStateException("recycled twice");
        recycled = true;
        live--;
    }

    public int dataSize() { return size; }
    public int dataAvail() { return size - position; }
    public int dataPosition() { return position; }
    public void setDataPosition(int value) { position = value; }

    /** Test-only: appends bytes with no length word or padding. */
    public void writeRaw(byte[] source, int offset, int length) {
        if (position + length > bytes.length) bytes = Arrays.copyOf(bytes, (position + length) * 2);
        System.arraycopy(source, offset, bytes, position, length);
        position += length;
        size = Math.max(size, position);
    }

    public void writeInt(int value) {
        writeRaw(new byte[]{(byte) value, (byte) (value >>> 8), (byte) (value >>> 16), (byte) (value >>> 24)}, 0, 4);
    }

    public int readInt() {
        reads++;
        if (dataAvail() < 4) return 0;
        int value = (bytes[position] & 255) | (bytes[position + 1] & 255) << 8
                | (bytes[position + 2] & 255) << 16 | (bytes[position + 3] & 255) << 24;
        position += 4;
        return value;
    }

    public void writeByteArray(byte[] source) { writeByteArray(source, 0, source.length); }

    public void writeByteArray(byte[] source, int offset, int length) {
        writeInt(length);
        writeRaw(source, offset, length);
        writeRaw(new byte[3], 0, padding(length));
    }

    public void readByteArray(byte[] target) {
        int length = readInt();
        if (length != target.length || dataAvail() < length + padding(length)) {
            throw new RuntimeException("bad array lengths");
        }
        System.arraycopy(bytes, position, target, 0, length);
        position += length + padding(length);
    }

    public void writeInterfaceToken(String descriptor) {
        writeByteArray(descriptor.getBytes(java.nio.charset.StandardCharsets.UTF_16LE));
    }

    public void enforceInterface(String descriptor) {
        byte[] expected = descriptor.getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        int length = readInt();
        if (length != expected.length || dataAvail() < length + padding(length)
                || !Arrays.equals(expected, Arrays.copyOfRange(bytes, position, position + length))) {
            throw new SecurityException("Binder invocation to an incorrect interface");
        }
        position += length + padding(length);
    }

    public void writeNoException() { writeInt(0); }

    public void readException() {
        if (readInt() != 0) throw new RuntimeException("remote exception");
    }

    private static int padding(int length) { return -length & 3; }
}
