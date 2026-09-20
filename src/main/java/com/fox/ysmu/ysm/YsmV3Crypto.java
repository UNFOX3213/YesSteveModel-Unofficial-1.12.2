package com.fox.ysmu.ysm;

/**
 * Java port of {@code CryptoUtils} from {@code YSMParser/algorithms/CryptoAlgorithms.cpp}.
 * <p>
 * The YSM v3 model file is protected by a two-stage stream cipher: a "modified ChaCha" pass whose
 * block size and round count are re-keyed from a CityHash of each freshly decrypted block, followed
 * by an MT19937-64 keystream XOR. The seeds below are the only thing tying the two sides together
 * and must not be altered.
 */
public final class YsmV3Crypto {

    private YsmV3Crypto() {}

    public static final long SEED_KEY_DERIVATION = 0xD017CBBA7B5D3581L;
    public static final long SEED_RES_VERIFICATION = 0xA62B1A2C43842BC3L;
    public static final long SEED_CACHE_DECRYPTION = 0xD1C3D1D13A99752BL;
    public static final long SEED_FILE_VERIFICATION = 0x9E5599DB80C67C29L;
    public static final long SEED_PACKET_VERIFICATION = 0xEE6FA63D570BD77BL;
    public static final long SEED_CACHE_VERIFICATION = 0xF346451E53A22261L;

    /** Builds the 56-byte {@code key || iv} buffer hashed throughout the scheme. */
    public static byte[] keyIv(byte[] key, int keyOff, byte[] iv, int ivOff) {
        byte[] keyIv = new byte[56];
        System.arraycopy(key, keyOff, keyIv, 0, 32);
        System.arraycopy(iv, ivOff, keyIv, 32, 24);
        return keyIv;
    }

    /**
     * Re-keys the cipher context from a hash of the block just processed and returns the size of the
     * next block. Mirrors {@code xchacha_update_state}.
     */
    private static int updateState(YsmXChaCha20 ctx, long hashV) {
        ctx.rounds = (int) (10 * Long.remainderUnsigned(hashV, 3) + 10);

        int lo = (int) (hashV & 0xFFFFFFFFL);
        int hi = (int) ((hashV >>> 32) & 0xFFFFFFFFL);

        for (int i = 4; i < 16; i++) {
            if (i % 2 == 0) {
                ctx.input[i] ^= lo;
            } else {
                ctx.input[i] ^= hi;
            }
        }

        return (int) (((hashV & 0x3FL) | 0x40L) << 6);
    }

    /**
     * Modified-ChaCha decryption. The block size and round count evolve from a CityHash of each
     * decrypted block, so this must stay in lockstep with the encryptor at every step.
     */
    public static byte[] modifiedChaChaDecrypt(byte[] data, int dataOff, int dataLen,
                                               byte[] key, int keyOff, byte[] iv, int ivOff, long seed) {
        byte[] keyIv = keyIv(key, keyOff, iv, ivOff);
        long hash2 = YsmCityHash64.cityHash64WithSeed(keyIv, 0, keyIv.length, seed);

        int nextRoundSize = (int) (((hash2 & 0x3FL) | 0x40L) << 6);
        int blockPointer = 0;

        YsmXChaCha20 ctx = new YsmXChaCha20();
        ctx.rounds = (int) (10 * Long.remainderUnsigned(hash2, 3) + 10);
        ctx.keySetup(key, keyOff, iv, ivOff);

        byte[] result = new byte[dataLen];
        int outPos = 0;

        while (blockPointer < dataLen) {
            if (blockPointer + nextRoundSize > dataLen) {
                nextRoundSize = dataLen - blockPointer;
            }

            byte[] block = new byte[nextRoundSize];
            System.arraycopy(data, dataOff + blockPointer, block, 0, nextRoundSize);
            blockPointer += nextRoundSize;

            byte[] dec = new byte[nextRoundSize];
            ctx.encryptBytes(block, 0, dec, 0, nextRoundSize);

            long resHash = YsmCityHash64.cityHash64WithSeed(dec, 0, dec.length, seed);
            nextRoundSize = updateState(ctx, resHash);

            System.arraycopy(dec, 0, result, outPos, dec.length);
            outPos += dec.length;
        }

        return result;
    }

    /** MT19937-64 keystream XOR, keyed by a CityHash of {@code key || iv}. */
    public static byte[] mt19937XorDecrypt(byte[] data, int dataOff, int dataLen,
                                           byte[] key, int keyOff, byte[] iv, int ivOff) {
        byte[] keyIv = keyIv(key, keyOff, iv, ivOff);
        long seed = YsmCityHash64.cityHash64WithSeed(keyIv, 0, keyIv.length, SEED_KEY_DERIVATION);

        YsmMt19937_64 mt = new YsmMt19937_64(seed);
        byte[] result = new byte[dataLen];

        int i = 0;
        while (i < dataLen) {
            long rnd = mt.next();
            for (int j = 0; j < 8 && i < dataLen; j++) {
                byte keystreamByte = (byte) ((rnd >>> (j * 8)) & 0xFF);
                result[i] = (byte) (data[dataOff + i] ^ keystreamByte);
                i++;
            }
        }

        return result;
    }
}
