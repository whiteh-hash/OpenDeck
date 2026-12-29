package com.opendeck.app;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;

/** Random access over an image, or over a file stored inside one. */
public interface ByteSource {
    long size() throws IOException;

    void readFully(long position, byte[] target, int offset, int length) throws IOException;

    default ByteBuffer read(long position, int length) throws IOException {
        byte[] data = new byte[length];
        readFully(position, data, 0, length);
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    static ByteSource of(FileChannel channel) {
        return new ByteSource() {
            public long size() throws IOException { return channel.size(); }

            public void readFully(long position, byte[] target, int offset, int length) throws IOException {
                if (position < 0) throw new IOException("Negative image offset");
                ByteBuffer buffer = ByteBuffer.wrap(target, offset, length);
                while (buffer.hasRemaining()) {
                    int n = channel.read(buffer, position);
                    if (n < 0) throw new EOFException("Image is truncated");
                    position += n;
                }
            }
        };
    }
}
