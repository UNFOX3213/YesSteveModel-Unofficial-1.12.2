package com.fox.ysmu.ysm;

/**
 * Java port of {@code YsmZstd} ({@code YSMParser/algorithms/YsmZstd.hpp}).
 * <p>
 * YSM stores Zstandard frames whose <i>block headers</i> are obfuscated: the block type is
 * permuted and the block size is XORed with {@code 0xD4E9}. {@link #wash} reverses that so the
 * result is a standard Zstandard frame that any conforming decoder can read. The frame header's
 * content-checksum flag is also cleared, because the checksum itself is modified by YSM and would
 * otherwise fail verification.
 */
public final class YsmZstd {

    private YsmZstd() {}

    private static final int STD_BT_RAW = 0;
    private static final int STD_BT_RLE = 1;
    private static final int STD_BT_COMPRESSED = 2;
    private static final int STD_BT_RESERVED = 3;

    private static final int YSM_SIZE_XOR = 0xD4E9;

    private static int calculateFrameHeaderSize(int fhd) {
        int size = 1;
        boolean singleSegment = ((fhd >> 5) & 1) == 1;

        int dictIdBits = fhd & 3;
        int dictIdSize = 0;
        if (dictIdBits == 1) {
            dictIdSize = 1;
        } else if (dictIdBits == 2) {
            dictIdSize = 2;
        } else if (dictIdBits == 3) {
            dictIdSize = 4;
        }

        int fcsBits = (fhd >> 6) & 3;
        int fcsSize = 0;
        if (fcsBits == 0) {
            fcsSize = singleSegment ? 1 : 0;
        } else if (fcsBits == 1) {
            fcsSize = 2;
        } else if (fcsBits == 2) {
            fcsSize = 4;
        } else {
            fcsSize = 8;
        }

        int windowDescSize = singleSegment ? 0 : 1;

        return size + windowDescSize + dictIdSize + fcsSize;
    }

    /**
     * Restores a YSM-obfuscated frame to a standard Zstandard frame.
     *
     * @param compressedData YSM-modified frame (starting at {@code offset})
     * @param offset         start of the frame
     * @param length         available bytes
     * @return the washed frame, truncated to exactly the first frame's extent so that a
     *         stale trailing checksum cannot confuse the decoder
     */
    public static byte[] wash(byte[] compressedData, int offset, int length) {
        if (length < 5) {
            throw new IllegalArgumentException("Invalid YSM zstd data length: " + length);
        }

        byte[] data = new byte[length];
        System.arraycopy(compressedData, offset, data, 0, length);

        long magic = (data[0] & 0xFFL)
                | ((data[1] & 0xFFL) << 8)
                | ((data[2] & 0xFFL) << 16)
                | ((data[3] & 0xFFL) << 24);
        if (magic != 0xFD2FB528L) {
            throw new IllegalArgumentException(
                    String.format("Not a standard ZSTD magic number (got 0x%08X)", magic));
        }

        // Clear the content-checksum flag: YSM's checksum is non-standard.
        int fhd = data[4] & 0xFF;
        data[4] = (byte) (fhd & 0xFB);

        int frameHeaderSize = calculateFrameHeaderSize(fhd);
        int pos = 4 + frameHeaderSize;

        while (pos + 3 <= data.length) {
            int b0 = data[pos] & 0xFF;
            int b1 = data[pos + 1] & 0xFF;
            int b2 = data[pos + 2] & 0xFF;

            int lastBlock = (b0 >> 7) & 1;
            int blockTypeYsm = (b0 >> 5) & 3;

            int rawSize = ((b0 & 0x1F) << 16) | b1 | (b2 << 8);
            int cSize = rawSize ^ YSM_SIZE_XOR;

            int blockTypeStd;
            switch (blockTypeYsm) {
                case 0:
                    blockTypeStd = STD_BT_COMPRESSED;
                    break;
                case 1:
                    blockTypeStd = STD_BT_RLE;
                    break;
                case 2:
                    blockTypeStd = STD_BT_RESERVED;
                    break;
                case 3:
                    blockTypeStd = STD_BT_RAW;
                    break;
                default:
                    throw new IllegalStateException("Unknown YSM block type: " + blockTypeYsm);
            }

            int stdHeader = lastBlock | (blockTypeStd << 1) | (cSize << 3);
            data[pos] = (byte) stdHeader;
            data[pos + 1] = (byte) (stdHeader >>> 8);
            data[pos + 2] = (byte) (stdHeader >>> 16);

            int blockDataSize = (blockTypeStd == STD_BT_RLE) ? 1 : cSize;
            pos += 3 + blockDataSize;

            if (lastBlock == 1) {
                break;
            }
        }

        if (pos < data.length) {
            byte[] trimmed = new byte[pos];
            System.arraycopy(data, 0, trimmed, 0, pos);
            return trimmed;
        }
        return data;
    }
}
