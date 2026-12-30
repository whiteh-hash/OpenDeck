package com.opendeck.app;

import org.junit.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/**
 * Inventory contract: the metadata walk must report exactly the bytes the
 * extraction writes on Android (hard links become copies there), and the walk
 * must terminate — a walk that finishes cannot loop.
 */
public class SquashFsInventoryTest {
    private static void command(String... args) throws Exception {
        Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readAllBytes();
        int status = process.waitFor();
        assertEquals("Command failed (" + String.join(" ", args) + "):\n"
                + new String(output, StandardCharsets.UTF_8), 0, status);
    }

    private static Path write(Path file, int size) throws IOException {
        Files.createDirectories(file.getParent());
        java.util.Random random = new java.util.Random(42);
        byte[] data = new byte[size];
        random.nextBytes(data);
        Files.write(file, data);
        return file;
    }

    private static Path buildSquashfs(Path fixture, String compression) throws Exception {
        Path squash = fixture.resolveSibling("image-" + compression + ".squashfs");
        command("mksquashfs", fixture.toString(), squash.toString(), "-comp", compression,
                "-noappend", "-quiet");
        return squash;
    }

    private static SquashFsInventory.Result open(Path squash) throws IOException {
        try (FileChannel channel = FileChannel.open(squash, StandardOpenOption.READ)) {
            return SquashFsInventory.inventory(ByteSource.of(channel));
        }
    }

    private static long perCopySum(Path fixture) throws IOException {
        long total = 0;
        try (var walk = Files.walk(fixture)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) total += Files.size(p);
        }
        return total;
    }

    @Test public void inventoryMatchesPerCopyExpansion() throws Exception {
        Path dir = Files.createTempDirectory("opendeck-inv");
        try {
            Path fixture = Files.createDirectories(dir.resolve("fixture/nested"));
            write(fixture.resolve("a.bin"), 2500_000);
            write(fixture.resolve("b.txt"), 100_000);
            write(fixture.resolve("orig.dat"), 20);
            write(fixture.resolve("nested/c.bin"), 300_000);
            Files.write(fixture.resolve("text.txt"), "hola opendeck ".repeat(8000).getBytes(StandardCharsets.UTF_8));
            // hard links: duplicated as full copies on Android
            Files.createLink(fixture.resolve("hard1.dat"), fixture.resolve("orig.dat"));
            Files.createLink(fixture.resolve("nested/hard2"), fixture.resolve("nested/c.bin"));

            Path squash = buildSquashfs(fixture, "gzip");
            SquashFsInventory.Result inv = open(squash);
            assertEquals("inventory must equal the per-copy expansion", perCopySum(fixture), inv.bytes);
            assertEquals("both hard links must be counted as copies", 2, inv.duplicateCopies);
            assertTrue("entries include files and directories", inv.entries >= 8);
        } finally {
            AtomicRootfsActivator.deleteTree(dir);
        }
    }

    @Test public void inventoryTerminatesAndMatchesOnMultiDirectoryImage() throws Exception {
        Path dir = Files.createTempDirectory("opendeck-inv2");
        try {
            Path fixture = Files.createDirectories(dir.resolve("fixture"));
            for (int i = 0; i < 12; i++) {
                Path sub = fixture.resolve("d" + i);
                Files.createDirectories(sub);
                write(sub.resolve("f" + i + ".bin"), 400_000 + i * 1000);
                write(sub.resolve("small" + i), 17 + i);
            }
            Path squash = buildSquashfs(fixture, "gzip");
            SquashFsInventory.Result inv = open(squash);
            // the walk finished (no loop) and reported the exact expansion
            assertEquals(perCopySum(fixture), inv.bytes);
        } finally {
            AtomicRootfsActivator.deleteTree(dir);
        }
    }
}
