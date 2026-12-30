package com.opendeck.app;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Reproducible, non-gating performance benchmark. CI prints timings and checks that
 * Java extraction remains byte-identical to the native unsquashfs reference.
 */
public class SquashFsPerformanceBenchmarkTest {
    private static long run(String... args) throws Exception {
        Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readAllBytes();
        int status = process.waitFor();
        assertEquals("Command failed (" + String.join(" ", args) + "):\n"
                + new String(output, StandardCharsets.UTF_8), 0, status);
        return output.length;
    }

    private static void assertTreesEqual(Path expected, Path actual) throws Exception {
        try (java.util.stream.Stream<Path> paths = Files.walk(expected)) {
            for (Path source : (Iterable<Path>) paths::iterator) {
                Path relative = expected.relativize(source);
                if (relative.toString().isEmpty()) continue;
                Path target = actual.resolve(relative);
                assertTrue("Missing extracted path: " + relative, Files.exists(target, LinkOption.NOFOLLOW_LINKS));
                if (Files.isSymbolicLink(source)) {
                    assertTrue("Expected symlink: " + relative, Files.isSymbolicLink(target));
                    assertEquals(Files.readSymbolicLink(source), Files.readSymbolicLink(target));
                } else if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                    assertTrue("Expected regular file: " + relative, Files.isRegularFile(target));
                    assertEquals("Different bytes: " + relative, -1L, Files.mismatch(source, target));
                } else if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
                    assertTrue("Expected directory: " + relative, Files.isDirectory(target));
                }
            }
        }
        try (java.util.stream.Stream<Path> paths = Files.walk(actual)) {
            long actualEntries = paths.count();
            try (java.util.stream.Stream<Path> expectedPaths = Files.walk(expected)) {
                assertEquals("Unexpected entries in extracted tree", expectedPaths.count(), actualEntries);
            }
        }
    }

    @Test
    public void benchmarksXzExtractionAndChecksAgainstUnsquashfs() throws Exception {
        Path temp = Files.createTempDirectory("opendeck-squashfs-benchmark");
        try {
            Path source = Files.createDirectories(temp.resolve("source"));
            Path image = temp.resolve("benchmark.squashfs");
            Path javaOutput = temp.resolve("java-output");
            Path nativeOutput = temp.resolve("unsquashfs-output");
            Random random = new Random(0x0D3C0DEL);
            byte[] payload = new byte[1024];
            for (int i = 0; i < 4096; i++) {
                Path dir = Files.createDirectories(source.resolve(String.format("dir-%02d", i % 64)));
                random.nextBytes(payload);
                Files.write(dir.resolve(String.format("file-%05d.bin", i)), payload);
            }

            run("mksquashfs", source.toString(), image.toString(), "-noappend",
                    "-no-progress", "-comp", "xz", "-b", "131072");
            long imageBytes = Files.size(image);

            AtomicInteger progressCalls = new AtomicInteger();
            long start = System.nanoTime();
            try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(image, StandardOpenOption.READ)) {
                new SquashFsExtractor(64L * 1024 * 1024, 10000).extract(
                        ByteSource.of(channel), javaOutput, ignored -> progressCalls.incrementAndGet());
            }
            long javaMillis = (System.nanoTime() - start) / 1_000_000L;

            start = System.nanoTime();
            run("unsquashfs", "-no-progress", "-d", nativeOutput.toString(), image.toString());
            long nativeMillis = (System.nanoTime() - start) / 1_000_000L;

            assertTreesEqual(source, javaOutput);
            assertTreesEqual(nativeOutput, javaOutput);
            assertTrue("Progress callbacks should be throttled, not one per file",
                    progressCalls.get() < 100);
            System.out.println("SQUASHFS_BENCH files=4096 image_bytes=" + imageBytes
                    + " java_ms=" + javaMillis + " unsquashfs_ms=" + nativeMillis
                    + " progress_callbacks=" + progressCalls.get()
                    + " speedup_vs_java=" + (javaMillis == 0 ? "n/a" : String.format(java.util.Locale.ROOT, "%.2fx", (double) javaMillis / Math.max(1, nativeMillis))));
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }
}
