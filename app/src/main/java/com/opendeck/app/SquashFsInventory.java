package com.opendeck.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Metadata-only SquashFS 4.0 inventory: walks the inode and directory tables
 * (no data blocks are decompressed) and reports the exact uncompressed size
 * the extraction will write, the entry count, and the duplicate-inode copies
 * (Android denies hard links, so each duplicate becomes a full copy).
 *
 * Used to check free space correctly before extracting and to show an honest
 * percentage during extraction: gzip/xz squashfs expands ~2.4x, so the
 * decompressed rootfs is much larger than the ISO that carries it.
 */
public final class SquashFsInventory {
    public static final class Result {
        public final long bytes; public final int entries; public final int duplicateCopies;
        public final int blockSize; public final long fragmentCount; public final int codecId;
        Result(long bytes, int entries, int duplicates, int blockSize, long fragmentCount, int codecId) {
            this.bytes = bytes; this.entries = entries; this.duplicateCopies = duplicates;
            this.blockSize = blockSize; this.fragmentCount = fragmentCount; this.codecId = codecId;
        }
        public String human() {
            return String.format(java.util.Locale.ROOT, "%.1f GiB", bytes / (1024d * 1024d * 1024d));
        }
    }

    private static final int METADATA = 8192;
    private static final int MAX_DEPTH = 128;

    private final ByteSource source;
    private BlockCodec codec;
    private int blockSize;
    private long inodeTable, directoryTable, fragmentCount;
    private long bytes;
    private int entries, duplicates;
    private final Set<Long> seenFiles = new HashSet<>();
    private final Set<Long> seenDirs = new HashSet<>();

    private SquashFsInventory(ByteSource image) { this.source = image; }

    public static Result inventory(ByteSource image) throws IOException {
        SquashFsInventory inv = new SquashFsInventory(image);
        return inv.run();
    }

    private Result run() throws IOException {
        ByteBuffer s = source.read(0, 96);
        if (s.getInt(0) != 0x73717368 || s.getShort(28) != 4) throw new IOException("Not a SquashFS 4 filesystem");
        blockSize = s.getInt(12);
        if (blockSize < 4096 || blockSize > 1 << 20 || Integer.bitCount(blockSize) != 1) {
            throw new IOException("Invalid SquashFS block size");
        }
        fragmentCount = s.getInt(16) & 0xffffffffL;
        codec = BlockCodec.forId(s.getShort(20));
        inodeTable = s.getLong(64);
        directoryTable = s.getLong(72);

        Inode root = inode(s.getLong(32));
        if (!root.isDirectory()) throw new IOException("SquashFS root is not a directory");
        seenDirs.add(root.number);
        directory(root, 0);
        return new Result(bytes, entries, duplicates, blockSize, fragmentCount, s.getShort(20) & 0xffff);
    }

    /** Sequential reader over consecutive metadata blocks (same layout as SquashFsExtractor). */
    private final class Metadata {
        private long next;
        private byte[] block = new byte[0];
        private int at;

        Metadata(long start, int offset) throws IOException {
            next = start;
            load();
            if (offset > block.length) throw new IOException("Invalid metadata offset");
            at = offset;
        }

        private void load() throws IOException {
            int header = source.read(next, 2).getShort(0) & 0xffff;
            int length = header & 0x7fff;
            if (length == 0 || length > METADATA) throw new IOException("Invalid metadata block");
            byte[] data = source.read(next + 2, length).array();
            block = (header & 0x8000) != 0 ? data : codec.decompress(data, METADATA);
            if (block.length == 0) throw new IOException("Empty metadata block");
            next += 2 + length;
            at = 0;
        }

        ByteBuffer take(int length) throws IOException {
            byte[] out = new byte[length];
            int done = 0;
            while (done < length) {
                if (at == block.length) load();
                int n = Math.min(length - done, block.length - at);
                System.arraycopy(block, at, out, done, n);
                at += n;
                done += n;
            }
            return ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        }

        int u16() throws IOException { return take(2).getShort() & 0xffff; }
        long u32() throws IOException { return take(4).getInt() & 0xffffffffL; }
        long u64() throws IOException { return take(8).getLong(); }
    }

    private static final class Inode {
        int type; long number, size, listingBlock; int listingOffset;
        boolean isDirectory() { return type == 1 || type == 8; }
    }

    private Inode inode(long reference) throws IOException {
        Metadata m = new Metadata(inodeTable + (reference >>> 16), (int) (reference & 0xffff));
        Inode i = new Inode();
        i.type = m.u16();
        m.u16(); // mode
        m.take(8);
        i.number = m.u32();
        switch (i.type) {
            case 1:
                i.listingBlock = m.u32(); m.u32();
                i.size = m.u16(); i.listingOffset = m.u16();
                break;
            case 8:
                m.u32(); i.size = m.u32(); i.listingBlock = m.u32(); m.u32(); m.u16();
                i.listingOffset = m.u16();
                break;
            case 2: case 9:
                if (i.type == 2) {
                    m.u32(); // start
                    m.u32(); // fragment
                    m.u32(); // fragment offset
                    i.size = m.u32();
                } else {
                    // extended inode: start(u64) comes first; file_size(u64) is the SECOND u64.
                    m.u64();
                    i.size = m.u64();
                    m.u64(); m.u32(); m.u32(); m.u32(); m.u32();
                }
                break;
            case 3: case 10:
                m.u32();
                int length = (int) m.u32();
                if (length == 0 || length > 4096) throw new IOException("Invalid symlink length");
                m.take(length);
                break;
            default:
                break;
        }
        return i;
    }

    private void directory(Inode dir, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("Directory tree is too deep");
        long remaining = dir.size - 3;
        if (remaining <= 0) return;
        Metadata m = new Metadata(directoryTable + dir.listingBlock, dir.listingOffset);
        while (remaining > 0) {
            long count = m.u32() + 1;
            long inodeBlock = m.u32();
            m.u32();
            remaining -= 12;
            if (count > 256) throw new IOException("Invalid directory header");
            for (int n = 0; n < count; n++) {
                int offset = m.u16();
                m.u16();
                m.u16();
                int length = m.u16() + 1;
                if (length > 256) throw new IOException("Invalid name length");
                m.take(length);
                remaining -= 8 + length;
                entry(inode((inodeBlock << 16) | offset), depth);
            }
        }
    }

    private void entry(Inode i, int depth) throws IOException {
        entries++;
        if (i.isDirectory()) {
            if (!seenDirs.add(i.number)) throw new IOException("Directory loop");
            directory(i, depth + 1); // recurse: children own the bytes
        } else if (i.type == 2 || i.type == 9) {
            // file: first occurrence writes its size; duplicates become full copies
            if (seenFiles.add(i.number)) bytes += i.size;
            else { bytes += i.size; duplicates++; }
        }
        // symlinks/devices/fifos occupy no data blocks
    }
}
