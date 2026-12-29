package com.opendeck.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Minimal read-only ISO9660/Joliet lookup, including multi-extent files (over 4 GiB). */
public final class Iso9660Reader {
    private static final int SECTOR = 2048;
    private static final int MAX_DIRECTORY = 16 * 1024 * 1024;

    private final ByteSource image;
    private long rootOffset;
    private int rootLength;
    private boolean joliet;

    public Iso9660Reader(ByteSource image) throws IOException {
        this.image = image;
        boolean found = false;
        for (int sector = 16; sector < 64; sector++) {
            ByteBuffer d = image.read((long) sector * SECTOR, SECTOR);
            if (!"CD001".equals(new String(d.array(), 1, 5, StandardCharsets.US_ASCII))) break;
            int type = d.get(0) & 255;
            if (type == 255) break;
            boolean isJoliet = type == 2 && d.get(88) == '%' && d.get(89) == '/';
            if (type == 1 && !joliet || isJoliet) {
                rootOffset = (d.getInt(156 + 2) & 0xffffffffL) * SECTOR;
                rootLength = d.getInt(156 + 10);
                joliet = isJoliet;
                found = true;
            }
        }
        if (!found) throw new IOException("Not an ISO9660 image");
    }

    /** Returns the content of a file such as "live/filesystem.squashfs". */
    public ByteSource open(String path) throws IOException {
        long offset = rootOffset;
        int length = rootLength;
        String[] parts = path.split("/");
        for (int i = 0; i < parts.length; i++) {
            boolean last = i == parts.length - 1;
            List<long[]> extents = find(offset, length, parts[i], !last);
            if (extents.isEmpty()) throw new IOException("Not found in ISO: " + path);
            if (last) return join(extents);
            offset = extents.get(0)[0];
            length = (int) extents.get(0)[1];
        }
        throw new IOException("Empty path");
    }

    private List<long[]> find(long offset, int length, String wanted, boolean directory) throws IOException {
        if (length <= 0 || length > MAX_DIRECTORY) throw new IOException("Invalid ISO directory size");
        ByteBuffer d = image.read(offset, length);
        List<long[]> extents = new ArrayList<>();
        int at = 0;
        while (at < length) {
            int record = d.get(at) & 255;
            if (record == 0) {
                at = (at / SECTOR + 1) * SECTOR;
                continue;
            }
            if (record < 34 || at + record > length) throw new IOException("Corrupt ISO directory");
            int flags = d.get(at + 25) & 255;
            int nameLength = d.get(at + 32) & 255;
            if (33 + nameLength > record) throw new IOException("Corrupt ISO file name");
            String name = new String(d.array(), at + 33, nameLength,
                    joliet ? StandardCharsets.UTF_16BE : StandardCharsets.US_ASCII);
            int version = name.indexOf(';');
            if (version >= 0) name = name.substring(0, version);
            if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
            if (name.equalsIgnoreCase(wanted) && ((flags & 2) != 0) == directory) {
                extents.add(new long[]{(d.getInt(at + 2) & 0xffffffffL) * SECTOR, d.getInt(at + 10) & 0xffffffffL});
                if ((flags & 0x80) == 0) break;
            }
            at += record;
        }
        return extents;
    }

    private ByteSource join(List<long[]> extents) {
        long total = 0;
        for (long[] e : extents) total += e[1];
        final long size = total;
        return new ByteSource() {
            public long size() { return size; }

            public void readFully(long position, byte[] target, int off, int len) throws IOException {
                if (position < 0 || len < 0 || position > size - len) throw new IOException("Read past end of ISO file");
                long start = 0;
                for (long[] e : extents) {
                    if (len == 0) break;
                    if (position < start + e[1]) {
                        int n = (int) Math.min(len, start + e[1] - position);
                        image.readFully(e[0] + position - start, target, off, n);
                        position += n;
                        off += n;
                        len -= n;
                    }
                    start += e[1];
                }
            }
        };
    }
}
