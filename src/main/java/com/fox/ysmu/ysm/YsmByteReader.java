package com.fox.ysmu.ysm;

/**
 * Little-endian / varint reader over a byte array, mirroring {@code BufferReader.hpp} from
 * YSMParser. The v3 payload uses LEB128-style varints (7 bits per byte, high bit = continue).
 */
public final class YsmByteReader {

    private final byte[] data;
    public int offset;

    public YsmByteReader(byte[] data) {
        this(data, 0);
    }

    public YsmByteReader(byte[] data, int offset) {
        this.data = data;
        this.offset = offset;
    }

    public int size() {
        return data.length;
    }

    public boolean isEof() {
        return offset >= data.length;
    }

    private void require(int n) {
        if (offset + n > data.length) {
            throw new IllegalStateException(
                    "YSM v3 buffer overrun: need " + n + " byte(s) at 0x" + Integer.toHexString(offset));
        }
    }

    public int readByte() {
        require(1);
        return data[offset++] & 0xFF;
    }

    /** Unsigned 32-bit varint (values are small in practice; returned as a non-negative long). */
    public long readVarint() {
        long value = 0;
        int shift = 0;
        int b;
        do {
            b = readByte();
            value |= ((long) (b & 0x7F)) << shift;
            shift += 7;
        } while ((b & 0x80) != 0);
        return value;
    }

    public int readInt() {
        require(4);
        int v = (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
        offset += 4;
        return v;
    }

    public float readFloat() {
        return Float.intBitsToFloat(readInt());
    }

    /** Length-prefixed UTF-8 string. */
    public String readString() {
        int len = (int) readVarint();
        if (len == 0) {
            return "";
        }
        require(len);
        String s = new String(data, offset, len, java.nio.charset.StandardCharsets.UTF_8);
        offset += len;
        return s;
    }

    /** Length-prefixed raw byte sequence. */
    public byte[] readByteSequence() {
        int len = (int) readVarint();
        if (len == 0) {
            return new byte[0];
        }
        require(len);
        byte[] out = new byte[len];
        System.arraycopy(data, offset, out, 0, len);
        offset += len;
        return out;
    }

    public float[] readVector3D() {
        return new float[] { readFloat(), readFloat(), readFloat() };
    }

    /** Throws unless the next varint is the expected value; mirrors the C++ assertion helpers. */
    public void expectVarint(long expected, String what) {
        long v = readVarint();
        if (v != expected) {
            throw new IllegalStateException(
                    what + ": expected " + expected + " but got " + v + " at 0x" + Integer.toHexString(offset));
        }
    }
}
