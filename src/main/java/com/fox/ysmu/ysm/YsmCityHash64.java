package com.fox.ysmu.ysm;

/**
 * Java port of the <b>YSM-modified</b> CityHash64.
 * <p>
 * Source of truth: {@code YSMParser/external/cityhash/src/city.cc} as shipped with the
 * author's YSMParser. This is <b>not</b> upstream Google CityHash: YSM replaced the three
 * primes and rewrote {@code Hash128to64}, so any stock CityHash implementation will produce
 * different values and cannot be used here.
 * <p>
 * Deliberate modifications carried over verbatim:
 * <ul>
 *   <li>{@code k0/k1/k2} use the YSM constants below, not the upstream ones.</li>
 *   <li>{@code Hash128to64} uses {@code kMul = 0xDE0F6EE09BDBAB91} and a different mixing
 *       formula from upstream.</li>
 * </ul>
 * All arithmetic is unsigned 64-bit, which Java's {@code long} reproduces exactly through
 * two's-complement wraparound; unsigned shifts use {@code >>>}.
 */
public final class YsmCityHash64 {

    private YsmCityHash64() {}

    /** YSM-Modified primes (upstream CityHash uses 0xc3a5c85c97cb3127 / 0xb492b66fbe98f273 / 0x9ae16a3b2f90404f). */
    private static final long K0 = 0xE4986A230E5AAA17L;
    private static final long K1 = 0x91AF10802CAB25A5L;
    private static final long K2 = 0xAF29CE778879D9C7L;

    /** YSM-Modified multiplier inside Hash128to64 (upstream is 0x9ddfea08eb382d69). */
    private static final long K_MUL = 0xDE0F6EE09BDBAB91L;

    private static long fetch64(byte[] s, int off) {
        return (s[off] & 0xFFL)
                | ((s[off + 1] & 0xFFL) << 8)
                | ((s[off + 2] & 0xFFL) << 16)
                | ((s[off + 3] & 0xFFL) << 24)
                | ((s[off + 4] & 0xFFL) << 32)
                | ((s[off + 5] & 0xFFL) << 40)
                | ((s[off + 6] & 0xFFL) << 48)
                | ((s[off + 7] & 0xFFL) << 56);
    }

    private static long fetch32(byte[] s, int off) {
        return (s[off] & 0xFFL)
                | ((s[off + 1] & 0xFFL) << 8)
                | ((s[off + 2] & 0xFFL) << 16)
                | ((s[off + 3] & 0xFFL) << 24);
    }

    private static long rotate(long val, int shift) {
        return shift == 0 ? val : ((val >>> shift) | (val << (64 - shift)));
    }

    private static long shiftMix(long val) {
        return val ^ (val >>> 47);
    }

    /** YSM-modified Hash128to64; {@code lo}/{@code hi} are the low/high halves of the pair. */
    private static long hash128to64(long lo, long hi) {
        long a = (lo ^ hi) * K_MUL;
        a = shiftMix(a) ^ lo;
        a = K_MUL * a;
        a = shiftMix(a);
        return K_MUL * a;
    }

    private static long hashLen16(long u, long v) {
        return hash128to64(u, v);
    }

    /** Upstream (unmodified) Murmur-inspired variant, still used by the 17..64 byte paths. */
    private static long hashLen16(long u, long v, long mul) {
        long a = (u ^ v) * mul;
        a ^= (a >>> 47);
        long b = (v ^ a) * mul;
        b ^= (b >>> 47);
        b *= mul;
        return b;
    }

    private static long hashLen0to16(byte[] s, int off, int len) {
        if (len >= 8) {
            long mul = K2 + (long) len * 2;
            long a = fetch64(s, off) + K2;
            long b = fetch64(s, off + len - 8);
            long c = rotate(b, 37) * mul + a;
            long d = (rotate(a, 25) + b) * mul;
            return hashLen16(c, d, mul);
        }
        if (len >= 4) {
            long mul = K2 + (long) len * 2;
            long a = fetch32(s, off);
            return hashLen16((long) len + (a << 3), fetch32(s, off + len - 4), mul);
        }
        if (len > 0) {
            long a = s[off] & 0xFFL;
            long b = s[off + (len >> 1)] & 0xFFL;
            long c = s[off + len - 1] & 0xFFL;
            long y = a + (b << 8);
            long z = (long) len + (c << 2);
            return shiftMix(y * K2 ^ z * K0) * K2;
        }
        return K2;
    }

    private static long hashLen17to32(byte[] s, int off, int len) {
        long mul = K2 + (long) len * 2;
        long a = fetch64(s, off) * K1;
        long b = fetch64(s, off + 8);
        long c = fetch64(s, off + len - 8) * mul;
        long d = fetch64(s, off + len - 16) * K2;
        return hashLen16(rotate(a + b, 43) + rotate(c, 30) + d,
                a + rotate(b + K2, 18) + c, mul);
    }

    /** Returns {@code {a, b}} in place of the C++ {@code pair<uint64,uint64>}. */
    private static long[] weakHashLen32WithSeeds(long w, long x, long y, long z, long a, long b) {
        a += w;
        b = rotate(b + a + z, 21);
        long c = a;
        a += x;
        a += y;
        b += rotate(a, 44);
        return new long[] { a + z, b + c };
    }

    private static long[] weakHashLen32WithSeeds(byte[] s, int off, long a, long b) {
        return weakHashLen32WithSeeds(fetch64(s, off), fetch64(s, off + 8),
                fetch64(s, off + 16), fetch64(s, off + 24), a, b);
    }

    private static long hashLen33to64(byte[] s, int off, int len) {
        long mul = K2 + (long) len * 2;
        long a = fetch64(s, off) * K2;
        long b = fetch64(s, off + 8);
        long c = fetch64(s, off + len - 24);
        long d = fetch64(s, off + len - 32);
        long e = fetch64(s, off + 16) * K2;
        long f = fetch64(s, off + 24) * 9;
        long g = fetch64(s, off + len - 8);
        long h = fetch64(s, off + len - 16) * mul;
        long u = rotate(a + g, 43) + (rotate(b, 30) + c) * 9;
        long v = ((a + g) ^ d) + f + 1;
        long w = Long.reverseBytes((u + v) * mul) + h;
        long x = rotate(e + f, 42) + c;
        long y = (Long.reverseBytes((v + w) * mul) + g) * mul;
        long z = e + f + c;
        a = Long.reverseBytes((x + z) * mul + y) + b;
        b = shiftMix((z + a) * mul + d + h) * mul;
        return b + x;
    }

    public static long cityHash64(byte[] s, int off, int len) {
        if (len <= 32) {
            if (len <= 16) {
                return hashLen0to16(s, off, len);
            }
            return hashLen17to32(s, off, len);
        }
        if (len <= 64) {
            return hashLen33to64(s, off, len);
        }

        long x = fetch64(s, off + len - 40);
        long y = fetch64(s, off + len - 16) + fetch64(s, off + len - 56);
        long z = hashLen16(fetch64(s, off + len - 48) + len, fetch64(s, off + len - 24));
        long[] v = weakHashLen32WithSeeds(s, off + len - 64, len, z);
        long[] w = weakHashLen32WithSeeds(s, off + len - 32, y + K1, x);
        x = x * K1 + fetch64(s, off);

        int p = off;
        int remaining = (len - 1) & ~63;
        do {
            x = rotate(x + y + v[0] + fetch64(s, p + 8), 37) * K1;
            y = rotate(y + v[1] + fetch64(s, p + 48), 42) * K1;
            x ^= w[1];
            y += v[0] + fetch64(s, p + 40);
            z = rotate(z + w[0], 33) * K1;
            v = weakHashLen32WithSeeds(s, p, v[1] * K1, x + w[0]);
            w = weakHashLen32WithSeeds(s, p + 32, z + w[1], y + fetch64(s, p + 16));
            long swap = z;
            z = x;
            x = swap;
            p += 64;
            remaining -= 64;
        } while (remaining != 0);

        return hashLen16(hashLen16(v[0], w[0]) + shiftMix(y) * K1 + z,
                hashLen16(v[1], w[1]) + x);
    }

    public static long cityHash64WithSeed(byte[] s, int off, int len, long seed) {
        return hashLen16(cityHash64(s, off, len) - K2, seed);
    }
}
