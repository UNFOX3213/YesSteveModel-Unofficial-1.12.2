package com.fox.ysmu.ysm;

/**
 * Java port of {@code std::mt19937_64} (the 64-bit Mersenne Twister used by
 * {@code CryptoUtils::MT19937Xor_Decrypt}).
 * <p>
 * Standard MT19937-64 parameters: n=312, m=156, matrix a=0xB5026F5AA96619E9, generator
 * multiplier f=6364136223846793005, shift 62 in the seeding recurrence. Byte-for-byte
 * compatibility with libstdc++ matters because the decrypted stream is order-dependent.
 */
public final class YsmMt19937_64 {

    private static final int N = 312;
    private static final int M = 156;
    private static final long MATRIX_A = 0xB5026F5AA96619E9L;
    private static final long UPPER_MASK = 0xFFFFFFFF80000000L;
    private static final long LOWER_MASK = 0x7FFFFFFFL;
    private static final long SEED_MULT = 6364136223846793005L;

    private final long[] state = new long[N];
    private int index = N + 1;

    public YsmMt19937_64(long seed) {
        seed(seed);
    }

    private void seed(long value) {
        state[0] = value;
        for (int i = 1; i < N; i++) {
            state[i] = SEED_MULT * (state[i - 1] ^ (state[i - 1] >>> 62)) + i;
        }
        index = N;
    }

    private void twist() {
        for (int i = 0; i < N; i++) {
            long x = (state[i] & UPPER_MASK) | (state[(i + 1) % N] & LOWER_MASK);
            long xA = x >>> 1;
            if ((x & 1) != 0) {
                xA ^= MATRIX_A;
            }
            state[i] = state[(i + M) % N] ^ xA;
        }
        index = 0;
    }

    public long next() {
        if (index >= N) {
            twist();
        }
        long y = state[index++];
        y ^= (y >>> 29) & 0x5555555555555555L;
        y ^= (y << 17) & 0x71D67FFFEDA60000L;
        y ^= (y << 37) & 0xFFF7EEE000000000L;
        y ^= (y >>> 43);
        return y;
    }
}
