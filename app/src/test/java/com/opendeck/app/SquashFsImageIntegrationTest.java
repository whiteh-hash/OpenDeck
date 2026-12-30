package com.opendeck.app;

import org.junit.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import static org.junit.Assert.*;

public class SquashFsImageIntegrationTest {
    private static final class CountingByteSource implements ByteSource {
        private final ByteSource delegate;
        int reads;

        CountingByteSource(ByteSource delegate) {
            this.delegate = delegate;
        }

        public long size() throws IOException {
            return delegate.size();
        }

        public void readFully(long position, byte[] target, int offset, int length) throws IOException {
            reads++;
            delegate.readFully(position, target, offset, length);
        }
    }

    private static void command(String... args) throws Exception {
        Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readAllBytes();
        int status = process.waitFor();
        assertEquals("Command failed (" + String.join(" ", args) + "):\n"
                + new String(output, StandardCharsets.UTF_8), 0, status);
    }

    private static void exerciseRealImage(String compression, int expectedCodec) throws Exception {
        Path temp = Files.createTempDirectory("opendeck-squashfs-" + compression);
        try {
            Path sourceRoot = Files.createDirectories(temp.resolve("source"));
            Path live = Files.createDirectories(sourceRoot.resolve("live"));
            Path squash = live.resolve("filesystem.squashfs");
            Path iso = temp.resolve("kali-live-fixture.iso");
            Path fixture = Files.createDirectories(temp.resolve("fixture"));
            Path executable = fixture.resolve("exec-tool");
            Files.write(executable, "#!/bin/sh\necho opendeck\n".getBytes(StandardCharsets.UTF_8));
            Files.setPosixFilePermissions(executable, EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
                    PosixFilePermission.OTHERS_EXECUTE));
            Files.createLink(fixture.resolve("exec-tool-hardlink"), executable);
            Files.createSymbolicLink(fixture.resolve("safe-link"), Paths.get("exec-tool"));
            Files.createSymbolicLink(fixture.resolve("escape-link"), Paths.get("../../outside-marker"));
            Files.createSymbolicLink(fixture.resolve("chain-a"), Paths.get("chain-b"));
            Files.createSymbolicLink(fixture.resolve("chain-b"), Paths.get("../../outside-marker"));

            Files.write(fixture.resolve("fragment-small.txt"),
                    "small fragment payload repeated for SquashFS fragment packing\n".repeat(4)
                            .getBytes(StandardCharsets.UTF_8));
            Path sparse = fixture.resolve("sparse.bin");
            try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(sparse.toFile(), "rw")) {
                file.setLength(4L * 1024 * 1024);
                file.seek(4L * 1024 * 1024 - 1);
                file.write(0x5a);
            }

            Path large = Files.createDirectories(fixture.resolve("large-directory"));
            for (int i = 0; i < 900; i++) {
                Files.write(large.resolve(String.format("entry-%04d.txt", i)),
                        ("entry-" + i + "-").repeat(8).getBytes(StandardCharsets.UTF_8));
            }

            command("mksquashfs", fixture.toString(), squash.toString(),
                    "-noappend", "-no-progress", "-comp", compression, "-b", "131072");
            assertTrue("mksquashfs did not create an image", Files.size(squash) > 96);
            command("xorriso", "-as", "mkisofs", "-quiet", "-R", "-J",
                    "-o", iso.toString(), sourceRoot.toString());
            assertTrue("xorriso did not create an ISO", Files.size(iso) > Files.size(squash));

            try (FileChannel channel = FileChannel.open(iso, StandardOpenOption.READ)) {
                ByteSource image = ByteSource.of(channel);
                ByteSource embedded = new Iso9660Reader(image).open("live/filesystem.squashfs");
                assertEquals(Files.size(squash), embedded.size());
                assertEquals(expectedCodec, embedded.read(20, 2).getShort(0) & 0xffff);
                assertTrue("fixture must exercise the SquashFS fragment table",
                        (embedded.read(16, 4).getInt(0) & 0xffffffffL) > 0);

                Path output = temp.resolve("extracted-rootfs");
                CountingByteSource counted = new CountingByteSource(embedded);
                int[] progressEvents = {0};
                new SquashFsExtractor(64L * 1024 * 1024, 5000).extract(counted, output,
                        bytes -> progressEvents[0]++);
                assertTrue("Progress must be throttled instead of notifying once per file; events="
                        + progressEvents[0], progressEvents[0] < 500);
                // The old extractor needs at least three source reads for each of
                // the 900 non-empty files: two metadata reads and one data read.
                assertTrue("Shared metadata and fragments must not be read once per file; reads="
                        + counted.reads, counted.reads < 2500);

                assertTrue(Files.isExecutable(output.resolve("exec-tool")));
                assertTrue(Files.isSameFile(output.resolve("exec-tool"),
                        output.resolve("exec-tool-hardlink")));
                assertTrue(Files.isSymbolicLink(output.resolve("safe-link")));
                assertEquals("exec-tool", Files.readSymbolicLink(output.resolve("safe-link")).toString());
                assertTrue(Files.isSymbolicLink(output.resolve("escape-link")));
                assertTrue(Files.isSymbolicLink(output.resolve("chain-a")));
                assertTrue(Files.isSymbolicLink(output.resolve("chain-b")));
                assertFalse("malicious symlink entries must not create files outside rootfs",
                        Files.exists(temp.resolve("outside-marker")));

                Path restoredSparse = output.resolve("sparse.bin");
                assertEquals(4L * 1024 * 1024, Files.size(restoredSparse));
                try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(restoredSparse.toFile(), "r")) {
                    file.seek(4L * 1024 * 1024 - 1);
                    assertEquals(0x5a, file.read());
                    file.seek(2L * 1024 * 1024);
                    assertEquals(0, file.read());
                }
                assertEquals(900, Files.list(output.resolve("large-directory")).count());
                assertEquals("fragment payload must survive extraction",
                        new String(Files.readAllBytes(output.resolve("fragment-small.txt")), StandardCharsets.UTF_8),
                        new String(Files.readAllBytes(fixture.resolve("fragment-small.txt")), StandardCharsets.UTF_8));
            }
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }

    @Test public void extractsGzipSquashfsEmbeddedInRealIso9660() throws Exception {
        exerciseRealImage("gzip", 1);
    }

    @Test public void extractsXzSquashfsEmbeddedInRealIso9660() throws Exception {
        exerciseRealImage("xz", 4);
    }

    @Test public void rejectsTruncatedSquashfsImage() throws Exception {
        Path temp = Files.createTempDirectory("opendeck-squashfs-truncated");
        try {
            Path truncated = temp.resolve("truncated.squashfs");
            Files.write(truncated, new byte[] { 'h', 's', 'q', 's' });
            try (FileChannel channel = FileChannel.open(truncated, StandardOpenOption.READ)) {
                try {
                    new SquashFsExtractor(1024, 10).extract(ByteSource.of(channel), temp.resolve("out"));
                    fail("truncated image must be rejected");
                } catch (IOException expected) { }
            }
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }
}
