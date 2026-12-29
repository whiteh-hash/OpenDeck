package com.opendeck.app;

import java.io.IOException;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Decompresses one SquashFS block. */
public interface BlockCodec {
    byte[] decompress(byte[] input, int maxOutput) throws IOException;

    BlockCodec ZLIB = (input, maxOutput) -> {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(input);
            byte[] out = new byte[maxOutput];
            int n = 0;
            while (!inflater.finished()) {
                int got = inflater.inflate(out, n, maxOutput - n);
                n += got;
                if (got == 0 && !inflater.finished()) throw new IOException("Corrupt or oversized block");
            }
            return java.util.Arrays.copyOf(out, n);
        } catch (DataFormatException e) {
            throw new IOException("Corrupt zlib block", e);
        } finally {
            inflater.end();
        }
    };

    static BlockCodec forId(int id) throws IOException {
        if (id == 1) return ZLIB;
        if (id == 4) return new XzBlockCodec();
        throw new IOException("Unsupported SquashFS compression id " + id + " (supported: 1 zlib, 4 xz)");
    }
}
