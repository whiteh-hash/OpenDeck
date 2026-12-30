package com.opendeck.app;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.tukaani.xz.ArrayCache;
import org.tukaani.xz.XZInputStream;

final class XzBlockCodec implements BlockCodec {
    private static final ArrayCache ARRAY_CACHE = ArrayCache.getDefaultCache();
    public byte[] decompress(byte[] input, int maxOutput) throws IOException {
        try (InputStream in = new XZInputStream(new ByteArrayInputStream(input), ARRAY_CACHE)) {
            byte[] out = new byte[maxOutput];
            int n = 0;
            while (n < maxOutput) {
                int got = in.read(out, n, maxOutput - n);
                if (got < 0) return java.util.Arrays.copyOf(out, n);
                n += got;
            }
            if (in.read() >= 0) throw new IOException("Oversized xz block");
            return out;
        }
    }
}
