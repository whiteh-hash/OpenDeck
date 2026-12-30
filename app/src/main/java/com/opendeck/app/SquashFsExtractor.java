package com.opendeck.app;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
    private static final int MAX_METADATA_CACHE_BLOCKS = 128;
    private static final long MAX_FRAGMENT_CACHE_BYTES = 4L * 1024 * 1024;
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
    private long lastProgressNanos;
    private final LinkedHashMap<Long, byte[]> metadataCache = new LinkedHashMap<>(128, 0.75f, true);
    private final LinkedHashMap<BlockKey, byte[]> fragmentCache = new LinkedHashMap<>(32, 0.75f, true);
    private long fragmentCacheBytes;

    private static final class BlockKey {
        final long position;
        final int raw;
        BlockKey(long position, int raw) { this.position = position; this.raw = raw; }
        @Override public int hashCode() { return 31 * Long.hashCode(position) + raw; }
        @Override public boolean equals(Object other) {
            if (!(other instanceof BlockKey)) return false;
            BlockKey key = (BlockKey) other;
            return position == key.position && raw == key.raw;
        }
    }
    private final Map<Long, Path> files = new HashMap<>();
    private final Set<Long> directories = new HashSet<>();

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
        lastProgressNanos = 0;
        metadataCache.clear();
        fragmentCache.clear();
        fragmentCacheBytes = 0;
        files.clear();
        directories.clear();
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
        publishProgress(true);
    }

    /** Sequential reader over consecutive metadata blocks. */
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
            long blockPosition = next;
            byte[] cached = metadataCache.get(blockPosition);
            if (cached != null) {
                block = cached;
                int header = source.read(blockPosition, 2).getShort(0) & 0xffff;
                next += 2 + (header & 0x7fff);
                at = 0;
                return;
            }
            int header = source.read(blockPosition, 2).getShort(0) & 0xffff;
            int length = header & 0x7fff;
            if (length == 0 || length > METADATA) throw new IOException("Invalid metadata block");
            byte[] data = source.read(blockPosition + 2, length).array();
            block = (header & 0x8000) != 0 ? data : codec.decompress(data, METADATA);
            if (block.length == 0) throw new IOException("Empty metadata block");
            metadataCache.put(blockPosition, block);
            while (metadataCache.size() > MAX_METADATA_CACHE_BLOCKS) {
                Iterator<Long> oldest = metadataCache.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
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
        m.take(8);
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
                i.target = new String(m.take((int) length).array(), StandardCharsets.UTF_8);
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
                String name = new String(m.take(length).array(), StandardCharsets.UTF_8);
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
        publishProgress(false);
    }

    private void publishProgress(boolean force) {
        if (progressObserver == null) return;
        long now = System.nanoTime();
        if (force || lastProgressNanos == 0 || now - lastProgressNanos >= PROGRESS_INTERVAL_NANOS) {
            lastProgressNanos = now;
            progressObserver.accept(written);
        }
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
                if (i.fragment >= fragmentCount) throw new IOException("Invalid fragment index");
                long table = source.read(fragmentTable + (i.fragment / 512) * 8, 8).getLong(0);
                ByteBuffer e = new Metadata(table, (int) (i.fragment % 512) * 16).take(16);
                byte[] data = fragmentBlock(e.getLong(0), e.getInt(8));
                if (i.fragmentOffset + left > data.length) throw new IOException("Fragment is too short");
                os.write(data, (int) i.fragmentOffset, (int) left);
            }
        }
    }

    private byte[] fragmentBlock(long position, int raw) throws IOException {
        BlockKey key = new BlockKey(position, raw);
        byte[] cached = fragmentCache.get(key);
        if (cached != null) return cached;
        byte[] decoded = block(position, raw);
        if (decoded.length <= MAX_FRAGMENT_CACHE_BYTES) {
            fragmentCache.put(key, decoded);
            fragmentCacheBytes += decoded.length;
            Iterator<Map.Entry<BlockKey, byte[]>> oldest = fragmentCache.entrySet().iterator();
            while (fragmentCacheBytes > MAX_FRAGMENT_CACHE_BYTES && oldest.hasNext()) {
                fragmentCacheBytes -= oldest.next().getValue().length;
                oldest.remove();
            }
        }
        return decoded;
    }

    private byte[] block(long position, int raw) throws IOException {
        int stored = raw & 0xffffff;
        if (stored > blockSize) throw new IOException("Invalid data block");
        byte[] data = source.read(position, stored).array();
        return (raw & 0x1000000) != 0 ? data : codec.decompress(data, blockSize);
    }

    private static void permissions(Path path, int mode) throws IOException {
        Set<PosixFilePermission> set = EnumSet.noneOf(PosixFilePermission.class);
        PosixFilePermission[] all = PosixFilePermission.values();
        for (int bit = 0; bit < 9; bit++) if ((mode & (0400 >> bit)) != 0) set.add(all[bit]);
        Files.setPosixFilePermissions(path, set);
    }
}
