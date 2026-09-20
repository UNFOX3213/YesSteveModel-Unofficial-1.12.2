package com.fox.ysmu.ysm;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import io.airlift.compress.zstd.ZstdInputStream;

/**
 * Decompresses a YSM-modified Zstandard frame.
 * <p>
 * The frame first has to be un-obfuscated by {@link YsmZstd#wash}; only then is it a standard
 * Zstandard frame. A streaming decoder is used because the payload does not always advertise its
 * decompressed size, and because the frame's declared checksum is not trustworthy.
 */
public final class YsmZstdCodec {

    private YsmZstdCodec() {}

    public static byte[] decompressWashed(byte[] ysmFrame) throws IOException {
        byte[] washed = YsmZstd.wash(ysmFrame, 0, ysmFrame.length);
        try (InputStream in = new ZstdInputStream(new ByteArrayInputStream(washed));
             ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, washed.length * 4))) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
