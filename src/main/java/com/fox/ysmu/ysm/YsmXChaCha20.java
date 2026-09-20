package com.fox.ysmu.ysm;

/**
 * Java port of the YSM-modified XChaCha20 from
 * {@code YSMParser/external/xchacha20/src/xchacha20.cc}.
 * <p>
 * The only deviation from the reference ChaCha implementation is that the number of rounds is
 * data-dependent ({@link #rounds}) instead of being fixed at 20. It is used for both the HChaCha
 * sub-key derivation in {@link #keySetup} and the block function, exactly as the C++ code does.
 * <p>
 * The 64-bit block counter lives in {@link #input}[12..13] and is <b>persisted across calls</b>,
 * matching the C++ context semantics: callers such as the model decryptor issue many
 * {@link #encryptBytes} calls against one context and expect a continuous keystream.
 */
public final class YsmXChaCha20 {

    /** Cipher state; {@code input[12..13]} is the little-endian block counter. */
    public final int[] input = new int[16];

    /** YSM-modified round count: 10, 20 or 30 depending on a CityHash of the key material. */
    public int rounds;

    private static int u8to32le(byte[] p, int off) {
        return (p[off] & 0xFF)
                | ((p[off + 1] & 0xFF) << 8)
                | ((p[off + 2] & 0xFF) << 16)
                | ((p[off + 3] & 0xFF) << 24);
    }

    private static void u32to8le(byte[] p, int off, int v) {
        p[off] = (byte) v;
        p[off + 1] = (byte) (v >>> 8);
        p[off + 2] = (byte) (v >>> 16);
        p[off + 3] = (byte) (v >>> 24);
    }

    /** HChaCha20 sub-key derivation. {@code out} receives 32 bytes. */
    public static void hchacha20(byte[] out, int outOff, byte[] in, int inOff, byte[] k, int kOff, int rounds) {
        int x0 = 0x61707865;
        int x1 = 0x3320646e;
        int x2 = 0x79622d32;
        int x3 = 0x6b206574;

        int x4 = u8to32le(k, kOff);
        int x5 = u8to32le(k, kOff + 4);
        int x6 = u8to32le(k, kOff + 8);
        int x7 = u8to32le(k, kOff + 12);
        int x8 = u8to32le(k, kOff + 16);
        int x9 = u8to32le(k, kOff + 20);
        int x10 = u8to32le(k, kOff + 24);
        int x11 = u8to32le(k, kOff + 28);
        int x12 = u8to32le(in, inOff);
        int x13 = u8to32le(in, inOff + 4);
        int x14 = u8to32le(in, inOff + 8);
        int x15 = u8to32le(in, inOff + 12);

        for (int i = 0; i < rounds; i += 2) {
            x0 += x4; x12 = Integer.rotateLeft(x12 ^ x0, 16);
            x8 += x12; x4 = Integer.rotateLeft(x4 ^ x8, 12);
            x0 += x4; x12 = Integer.rotateLeft(x12 ^ x0, 8);
            x8 += x12; x4 = Integer.rotateLeft(x4 ^ x8, 7);

            x1 += x5; x13 = Integer.rotateLeft(x13 ^ x1, 16);
            x9 += x13; x5 = Integer.rotateLeft(x5 ^ x9, 12);
            x1 += x5; x13 = Integer.rotateLeft(x13 ^ x1, 8);
            x9 += x13; x5 = Integer.rotateLeft(x5 ^ x9, 7);

            x2 += x6; x14 = Integer.rotateLeft(x14 ^ x2, 16);
            x10 += x14; x6 = Integer.rotateLeft(x6 ^ x10, 12);
            x2 += x6; x14 = Integer.rotateLeft(x14 ^ x2, 8);
            x10 += x14; x6 = Integer.rotateLeft(x6 ^ x10, 7);

            x3 += x7; x15 = Integer.rotateLeft(x15 ^ x3, 16);
            x11 += x15; x7 = Integer.rotateLeft(x7 ^ x11, 12);
            x3 += x7; x15 = Integer.rotateLeft(x15 ^ x3, 8);
            x11 += x15; x7 = Integer.rotateLeft(x7 ^ x11, 7);

            x0 += x5; x15 = Integer.rotateLeft(x15 ^ x0, 16);
            x10 += x15; x5 = Integer.rotateLeft(x5 ^ x10, 12);
            x0 += x5; x15 = Integer.rotateLeft(x15 ^ x0, 8);
            x10 += x15; x5 = Integer.rotateLeft(x5 ^ x10, 7);

            x1 += x6; x12 = Integer.rotateLeft(x12 ^ x1, 16);
            x11 += x12; x6 = Integer.rotateLeft(x6 ^ x11, 12);
            x1 += x6; x12 = Integer.rotateLeft(x12 ^ x1, 8);
            x11 += x12; x6 = Integer.rotateLeft(x6 ^ x11, 7);

            x2 += x7; x13 = Integer.rotateLeft(x13 ^ x2, 16);
            x8 += x13; x7 = Integer.rotateLeft(x7 ^ x8, 12);
            x2 += x7; x13 = Integer.rotateLeft(x13 ^ x2, 8);
            x8 += x13; x7 = Integer.rotateLeft(x7 ^ x8, 7);

            x3 += x4; x14 = Integer.rotateLeft(x14 ^ x3, 16);
            x9 += x14; x4 = Integer.rotateLeft(x4 ^ x9, 12);
            x3 += x4; x14 = Integer.rotateLeft(x14 ^ x3, 8);
            x9 += x14; x4 = Integer.rotateLeft(x4 ^ x9, 7);
        }

        u32to8le(out, outOff, x0);
        u32to8le(out, outOff + 4, x1);
        u32to8le(out, outOff + 8, x2);
        u32to8le(out, outOff + 12, x3);
        u32to8le(out, outOff + 16, x12);
        u32to8le(out, outOff + 20, x13);
        u32to8le(out, outOff + 24, x14);
        u32to8le(out, outOff + 28, x15);
    }

    /**
     * Sets up key/IV. {@link #rounds} must already be assigned: like the C++ version, the
     * HChaCha step uses the same (possibly modified) round count.
     */
    public void keySetup(byte[] k, int kOff, byte[] iv, int ivOff) {
        byte[] k2 = new byte[32];
        hchacha20(k2, 0, iv, ivOff, k, kOff, rounds);

        input[0] = 0x61707865;
        input[1] = 0x3320646e;
        input[2] = 0x79622d32;
        input[3] = 0x6b206574;
        input[4] = u8to32le(k2, 0);
        input[5] = u8to32le(k2, 4);
        input[6] = u8to32le(k2, 8);
        input[7] = u8to32le(k2, 12);
        input[8] = u8to32le(k2, 16);
        input[9] = u8to32le(k2, 20);
        input[10] = u8to32le(k2, 24);
        input[11] = u8to32le(k2, 28);
        input[12] = 0;
        input[13] = 0;
        input[14] = u8to32le(iv, ivOff + 16);
        input[15] = u8to32le(iv, ivOff + 20);
    }

    /** XORs the keystream into {@code m} and writes the result to {@code c}. */
    public void encryptBytes(byte[] m, int mOff, byte[] c, int cOff, int bytes) {
        if (bytes == 0) {
            return;
        }

        int j0 = input[0], j1 = input[1], j2 = input[2], j3 = input[3];
        int j4 = input[4], j5 = input[5], j6 = input[6], j7 = input[7];
        int j8 = input[8], j9 = input[9], j10 = input[10], j11 = input[11];
        int j12 = input[12], j13 = input[13], j14 = input[14], j15 = input[15];

        byte[] tmp = new byte[64];
        int idx = 0;
        int remaining = bytes;

        while (true) {
            int x0 = j0, x1 = j1, x2 = j2, x3 = j3;
            int x4 = j4, x5 = j5, x6 = j6, x7 = j7;
            int x8 = j8, x9 = j9, x10 = j10, x11 = j11;
            int x12 = j12, x13 = j13, x14 = j14, x15 = j15;

            for (int i = rounds; i > 0; i -= 2) {
                x0 += x4; x12 = Integer.rotateLeft(x12 ^ x0, 16);
                x8 += x12; x4 = Integer.rotateLeft(x4 ^ x8, 12);
                x0 += x4; x12 = Integer.rotateLeft(x12 ^ x0, 8);
                x8 += x12; x4 = Integer.rotateLeft(x4 ^ x8, 7);

                x1 += x5; x13 = Integer.rotateLeft(x13 ^ x1, 16);
                x9 += x13; x5 = Integer.rotateLeft(x5 ^ x9, 12);
                x1 += x5; x13 = Integer.rotateLeft(x13 ^ x1, 8);
                x9 += x13; x5 = Integer.rotateLeft(x5 ^ x9, 7);

                x2 += x6; x14 = Integer.rotateLeft(x14 ^ x2, 16);
                x10 += x14; x6 = Integer.rotateLeft(x6 ^ x10, 12);
                x2 += x6; x14 = Integer.rotateLeft(x14 ^ x2, 8);
                x10 += x14; x6 = Integer.rotateLeft(x6 ^ x10, 7);

                x3 += x7; x15 = Integer.rotateLeft(x15 ^ x3, 16);
                x11 += x15; x7 = Integer.rotateLeft(x7 ^ x11, 12);
                x3 += x7; x15 = Integer.rotateLeft(x15 ^ x3, 8);
                x11 += x15; x7 = Integer.rotateLeft(x7 ^ x11, 7);

                x0 += x5; x15 = Integer.rotateLeft(x15 ^ x0, 16);
                x10 += x15; x5 = Integer.rotateLeft(x5 ^ x10, 12);
                x0 += x5; x15 = Integer.rotateLeft(x15 ^ x0, 8);
                x10 += x15; x5 = Integer.rotateLeft(x5 ^ x10, 7);

                x1 += x6; x12 = Integer.rotateLeft(x12 ^ x1, 16);
                x11 += x12; x6 = Integer.rotateLeft(x6 ^ x11, 12);
                x1 += x6; x12 = Integer.rotateLeft(x12 ^ x1, 8);
                x11 += x12; x6 = Integer.rotateLeft(x6 ^ x11, 7);

                x2 += x7; x13 = Integer.rotateLeft(x13 ^ x2, 16);
                x8 += x13; x7 = Integer.rotateLeft(x7 ^ x8, 12);
                x2 += x7; x13 = Integer.rotateLeft(x13 ^ x2, 8);
                x8 += x13; x7 = Integer.rotateLeft(x7 ^ x8, 7);

                x3 += x4; x14 = Integer.rotateLeft(x14 ^ x3, 16);
                x9 += x14; x4 = Integer.rotateLeft(x4 ^ x9, 12);
                x3 += x4; x14 = Integer.rotateLeft(x14 ^ x3, 8);
                x9 += x14; x4 = Integer.rotateLeft(x4 ^ x9, 7);
            }

            u32to8le(tmp, 0, x0 + j0);
            u32to8le(tmp, 4, x1 + j1);
            u32to8le(tmp, 8, x2 + j2);
            u32to8le(tmp, 12, x3 + j3);
            u32to8le(tmp, 16, x4 + j4);
            u32to8le(tmp, 20, x5 + j5);
            u32to8le(tmp, 24, x6 + j6);
            u32to8le(tmp, 28, x7 + j7);
            u32to8le(tmp, 32, x8 + j8);
            u32to8le(tmp, 36, x9 + j9);
            u32to8le(tmp, 40, x10 + j10);
            u32to8le(tmp, 44, x11 + j11);
            u32to8le(tmp, 48, x12 + j12);
            u32to8le(tmp, 52, x13 + j13);
            u32to8le(tmp, 56, x14 + j14);
            u32to8le(tmp, 60, x15 + j15);

            j12 += 1;
            if (j12 == 0) {
                j13 += 1;
            }

            int n = Math.min(remaining, 64);
            for (int i = 0; i < n; i++) {
                c[cOff + idx + i] = (byte) (m[mOff + idx + i] ^ tmp[i]);
            }
            idx += n;
            remaining -= n;
            if (remaining <= 0) {
                break;
            }
        }

        input[12] = j12;
        input[13] = j13;
    }
}
