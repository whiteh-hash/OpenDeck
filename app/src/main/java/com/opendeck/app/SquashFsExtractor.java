package com.opendeck.app;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

/**
 * SquashFS 4.0 extractor. It only creates entries with createDirectory, CREATE_NEW and
 * createSymbolicLink, inside directories it has just created, so it never writes through a link.
 * Symlink targets are kept verbatim because PRoot resolves them inside the guest.
 * Device nodes, FIFOs and sockets are skipped. Ownership and setuid bits are not preserved.
 */
public final class SquashFsExtractor {
    private static final int METADATA = 8192;
    private static final int MAX_DEPTH = 128;
    /* Metadata blocks are small, but inode lookup can revisit the same block often. */
    private static final int METADATA_CACHE_BLOCKS = 128;
    /* Fragments are shared by many small files. Bound both entries and bytes so an
     * extraction does not retain a sizeable part of the rootfs in memory. */
    private static final int FRAGMENT_CACHE_BLOCKS = 32;
    private static final int FRAGMENT_CACHE_BYTES = 8 * 1024 * 1024;
    private static final long PROGRESS_INTERVAL_BYTES = 64L * 1024 * 1024;
    private static final long PROGRESS_INTERVAL_NANOS = 250_000_000L;

    private final long maxBytes;
    private final int maxEntries;

    private ByteSource source;
    private BlockCodec codec;
    private int blockSize;
    private long inodeTable, directoryTable, fragmentTable, fragmentCount;
    private long written;
    private int entries;
    private java.util.function.LongConsumer progressObserver;
    private final Map<Long, Path> files = new HashMap<>();
    private final Set<Long> directories = new HashSet<>();
    private final Map<Long, MetadataBlock> metadataCache =
            new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Long, byte[]> fragmentCache =
            new LinkedHashMap<>(16, 0.75f, true);
    private int fragmentCacheBytes;
    private long lastProgressBytes = -1;
    private long lastProgressNanos;

    public SquashFsExtractor(long maxBytes, int maxEntries) {
        if (maxBytes <= 0 || maxEntries <= 0) throw new IllegalArgumentException();
        this.maxBytes = maxBytes;
        this.maxEntries = maxEntries;
    }

    /** destination must not exist or be an empty directory. */
    public synchronized void extract(ByteSource image, Path destination) throws IOException {
        extract(image, destination, null);
    }

    public synchronized void extract(ByteSource image, Path destination, java.util.function.LongConsumer progress) throws IOException {
        progressObserver = progress;
        source = image;
        written = 0;
        entries = 0;
        files.clear();
        directories.clear();
        metadataCache.clear();
        fragmentCache.clear();
        fragmentCacheBytes = 0;
        lastProgressBytes = -1;
        lastProgressNanos = 0;
        try {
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
            fragmentTable = s.getLong(80);

            Files.createDirectories(destination);
            try (DirectoryStream<Path> existing = Files.newDirectoryStream(destination)) {
                if (existing.iterator().hasNext()) throw new IOException("Destination is not empty");
            }
            Inode root = inode(s.getLong(32));
            if (!root.isDirectory()) throw new IOException("SquashFS root is not a directory");
            directories.add(root.number);
            directory(root, destination, 0);
            permissions(destination, root.mode | 0700);
            emitProgress(true);
        } finally {
            // Do not retain image data after extraction, especially on memory-constrained phones.
            metadataCache.clear();
            fragmentCache.clear();
            fragmentCacheBytes = 0;
        }
    }

    private static final class MetadataBlock {
        final byte[] data;
        final int storedLength;
        MetadataBlock(byte[] data, int storedLength) {
            this.data = data;
            this.storedLength = storedLength;
        }
    }

    /** Sequential reader over consecutive metadata blocks. */
    private final class Metadata {
        private long next;
        private byte[] block = new byte[0];
        private byte[] scratch = new byte[8];
        private int at;

        Metadata(long start, int offset) throws IOException {
            next = start;
            load();
            if (offset > block.length) throw new IOException("Invalid metadata offset");
            at = offset;
        }

        private void load() throws IOException {
            long blockStart = next;
            MetadataBlock cached = metadataCache.get(blockStart);
            if (cached != null) {
                block = cached.data;
                next = blockStart + 2 + cached.storedLength;
                at = 0;
                return;
            }
            int header = source.read(blockStart, 2).getShort(0) & 0xffff;
            int length = header & 0x7fff;
            if (length == 0 || length > METADATA) throw new IOException("Invalid metadata block");
            byte[] data = source.read(blockStart + 2, length).array();
            block = (header & 0x8000) != 0 ? data : codec.decompress(data, METADATA);
            if (block.length == 0) throw new IOException("Empty metadata block");
            metadataCache.put(blockStart, new MetadataBlock(block, length));
            trimMetadataCache();
            next = blockStart + 2 + length;
            at = 0;
        }

        private byte[] readBytes(int length) throws IOException {
            if (length < 0) throw new IOException("Invalid metadata read");
            if (scratch.length < length) scratch = new byte[length];
            int done = 0;
            while (done < length) {
                if (at == block.length) load();
                int n = Math.min(length - done, block.length - at);
                System.arraycopy(block, at, scratch, done, n);
                at += n;
                done += n;
            }
            return scratch;
        }

        String string(int length) throws IOException {
            byte[] bytes = readBytes(length);
            return new String(bytes, 0, length, StandardCharsets.UTF_8);
        }

        void skip(int length) throws IOException {
            int left = length;
            while (left > 0) {
                if (at == block.length) load();
                int n = Math.min(left, block.length - at);
                at += n;
                left -= n;
            }
        }

        int u16() throws IOException {
            byte[] b = readBytes(2);
            return (b[0] & 0xff) | ((b[1] & 0xff) << 8);
        }

        long u32() throws IOException {
            byte[] b = readBytes(4);
            return (b[0] & 0xffL) | ((b[1] & 0xffL) << 8)
                    | ((b[2] & 0xffL) << 16) | ((b[3] & 0xffL) << 24);
        }

        long u64() throws IOException {
            byte[] b = readBytes(8);
            long value = 0;
            for (int n = 0; n < 8; n++) value |= (b[n] & 0xffL) << (n * 8);
            return value;
        }
    }

    private void trimMetadataCache() {
        while (metadataCache.size() > METADATA_CACHE_BLOCKS) {
            Iterator<Long> iterator = metadataCache.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
    }

    private static final class Inode {
        int type, mode, listingOffset;
        long number, size, start, listingBlock, fragment, fragmentOffset;
        int[] blocks;
        String target;

        boolean isDirectory() { return type == 1 || type == 8; }
    }

    private Inode inode(long reference) throws IOException {
        Metadata m = new Metadata(inodeTable + (reference >>> 16), (int) (reference & 0xffff));
        Inode i = new Inode();
        i.type = m.u16();
        i.mode = m.u16();
        m.skip(8);
        i.number = m.u32();
        switch (i.type) {
            case 1:
                i.listingBlock = m.u32();
                m.u32();
                i.size = m.u16();
                i.listingOffset = m.u16();
                break;
            case 8:
                m.u32();
                i.size = m.u32();
                i.listingBlock = m.u32();
                m.u32();
                m.u16();
                i.listingOffset = m.u16();
                break;
            case 2:
                i.start = m.u32();
                i.fragment = m.u32();
                i.fragmentOffset = m.u32();
                i.size = m.u32();
                blockList(m, i);
                break;
            case 9:
                i.start = m.u64();
                i.size = m.u64();
                m.u64();
                m.u32();
                i.fragment = m.u32();
                i.fragmentOffset = m.u32();
                m.u32();
                blockList(m, i);
                break;
            case 3:
            case 10:
                m.u32();
                long length = m.u32();
                if (length == 0 || length > 4096) throw new IOException("Invalid symlink length");
                i.target = m.string((int) length);
                break;
            default:
                break;
        }
        return i;
    }

    private void blockList(Metadata m, Inode i) throws IOException {
        if (i.size < 0 || i.size > maxBytes) throw new IOException("Expanded rootfs exceeds size limit");
        long count = i.fragment == 0xffffffffL ? (i.size + blockSize - 1) / blockSize : i.size / blockSize;
        i.blocks = new int[(int) count];
        for (int n = 0; n < count; n++) i.blocks[n] = (int) m.u32();
    }

    private void directory(Inode dir, Path path, int depth) throws IOException {
        checkCancelled();
        if (depth > MAX_DEPTH) throw new IOException("Directory tree is too deep");
        long remaining = dir.size - 3;
        if (remaining <= 0) return;
        Metadata m = new Metadata(directoryTable + dir.listingBlock, dir.listingOffset);
        while (remaining > 0) {
            checkCancelled();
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
                String name = m.string(length);
                remaining -= 8 + length;
                if (name.equals(".") || name.equals("..") || name.indexOf('/') >= 0 || name.indexOf('\0') >= 0) {
                    throw new IOException("Unsafe file name");
                }
                entry(inode((inodeBlock << 16) | offset), path.resolve(name), depth);
            }
        }
    }

    private void entry(Inode i, Path out, int depth) throws IOException {
        checkCancelled();
        if (++entries > maxEntries) throw new IOException("Entry limit exceeded");
        if (i.isDirectory()) {
            if (!directories.add(i.number)) throw new IOException("Directory loop");
            Files.createDirectory(out);
            directory(i, out, depth + 1);
            permissions(out, i.mode | 0700);
        } else if (i.target != null) {
            Files.createSymbolicLink(out, Paths.get(i.target));
        } else if (i.blocks != null) {
            Path first = files.get(i.number);
            if (first == null) {
                file(i, out);
                permissions(out, i.mode | 0400);
                files.put(i.number, out);
            } else {
                hardLink(first, out, i);
            }
        }
    }

    /** Android denies link() in app storage, so fall back to a copy. */
    private void hardLink(Path first, Path out, Inode i) throws IOException {
        try {
            Files.createLink(out, first);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            count(i.size);
            Files.copy(first, out, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Installation cancelled");
    }

    private void count(long bytes) throws IOException {
        written += bytes;
        if (written > maxBytes) throw new IOException("Expanded rootfs exceeds size limit");
        emitProgress(false);
    }

    private void emitProgress(boolean force) {
        if (progressObserver == null) return;
        long now = System.nanoTime();
        if (!force && lastProgressBytes >= 0
                && written - lastProgressBytes < PROGRESS_INTERVAL_BYTES
                && now - lastProgressNanos < PROGRESS_INTERVAL_NANOS) {
            return;
        }
        if (force && lastProgressBytes == written) return;
        progressObserver.accept(written);
        lastProgressBytes = written;
        // Measure after the callback: a slow Android notification must not
        // make every subsequent file look like an expired progress interval.
        lastProgressNanos = System.nanoTime();
    }

    private void file(Inode i, Path out) throws IOException {
        count(i.size);
        try (OutputStream os = Files.newOutputStream(out, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            long left = i.size;
            long position = i.start;
            for (int raw : i.blocks) {
                checkCancelled();
                int expected = (int) Math.min(left, blockSize);
                int stored = raw & 0xffffff;
                byte[] data = stored == 0 ? new byte[expected] : block(position, raw);
                if (data.length != expected) throw new IOException("Unexpected block length");
                os.write(data);
                position += stored;
                left -= expected;
            }
            if (left > 0) {
                byte[] data = fragmentBlock(i.fragment);
                if (i.fragmentOffset + left > data.length) throw new IOException("Fragment is too short");
                os.write(data, (int) i.fragmentOffset, (int) left);
            }
        }
    }

    private byte[] block(long position, int raw) throws IOException {
        int stored = raw & 0xffffff;
        if (stored > blockSize) throw new IOException("Invalid data block");
        byte[] data = source.read(position, stored).array();
        return (raw & 0x1000000) != 0 ? data : codec.decompress(data, blockSize);
    }

    private byte[] fragmentBlock(long fragment) throws IOException {
        if (fragment < 0 || fragment >= fragmentCount) throw new IOException("Invalid fragment index");
        byte[] cached = fragmentCache.get(fragment);
        if (cached != null) return cached;
        long table = source.read(fragmentTable + (fragment / 512) * 8, 8).getLong(0);
        Metadata entry = new Metadata(table, (int) (fragment % 512) * 16);
        long position = entry.u64();
        int raw = (int) entry.u32();
        entry.skip(4); // unused fragment-entry field; retain the original bounds check
        byte[] data = block(position, raw);
        fragmentCache.put(fragment, data);
        fragmentCacheBytes += data.length;
        while (!fragmentCache.isEmpty()
                && (fragmentCache.size() > FRAGMENT_CACHE_BLOCKS
                || fragmentCacheBytes > FRAGMENT_CACHE_BYTES)) {
            Iterator<Map.Entry<Long, byte[]>> iterator = fragmentCache.entrySet().iterator();
            Map.Entry<Long, byte[]> eldest = iterator.next();
            fragmentCacheBytes -= eldest.getValue().length;
            iterator.remove();
        }
        return data;
    }

    private static void permissions(Path path, int mode) throws IOException {
        Set<PosixFilePermission> set = EnumSet.noneOf(PosixFilePermission.class);
        PosixFilePermission[] all = PosixFilePermission.values();
        for (int bit = 0; bit < 9; bit++) if ((mode & (0400 >> bit)) != 0) set.add(all[bit]);
        Files.setPosixFilePermissions(path, set);
    }
}
