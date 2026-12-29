package com.opendeck.app;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.Test;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.XZOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

public class SafeTarExtractorSecurityTest {
    private static byte[] archive(Entry... entries) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (XZOutputStream xz = new XZOutputStream(bytes, new LZMA2Options());
             TarArchiveOutputStream tar = new TarArchiveOutputStream(xz)) {
            for (Entry item : entries) {
                TarArchiveEntry entry = new TarArchiveEntry(item.name);
                if (item.type == Entry.FILE) {
                    entry.setSize(item.data.length);
                    entry.setMode(0644);
                } else if (item.type == Entry.SYMLINK) {
                    entry.setLinkName(item.target);
                    entry.setLinkFlag((byte) '2');
                } else if (item.type == Entry.HARDLINK) {
                    entry.setLinkName(item.target);
                    entry.setLinkFlag((byte) '1');
                }
                tar.putArchiveEntry(entry);
                if (item.type == Entry.FILE) tar.write(item.data);
                tar.closeArchiveEntry();
            }
            tar.finish();
        }
        return bytes.toByteArray();
    }

    private static void extract(Path dir, Entry... entries) throws Exception {
        Path file = dir.resolve("fixture.tar.xz");
        Files.write(file, archive(entries));
        new SafeTarExtractor(1024 * 1024, 100).extractXz(file, dir.resolve("root"));
    }

    @Test public void defersSymlinksUntilAllFilesAreWritten() throws Exception {
        Path dir = Files.createTempDirectory("extract-symlink-order");
        try {
            extract(dir,
                Entry.symlink("alias", "real"),
                Entry.file("alias/payload", "inside"),
                Entry.file("real/marker", "marker"));
            assertEquals("inside", new String(Files.readAllBytes(dir.resolve("root/alias/payload")), StandardCharsets.UTF_8));
            assertTrue(Files.isSymbolicLink(dir.resolve("root/alias")));
        } finally { AtomicRootfsActivator.deleteTree(dir); }
    }

    @Test public void rejectsChainedSymlinkEscapeWithoutWritingOutsideRoot() throws Exception {
        Path dir = Files.createTempDirectory("extract-symlink-escape");
        Path outside = dir.resolve("outside");
        try {
            Path archive = dir.resolve("malicious.tar.xz");
            Files.write(archive, archive(
                Entry.symlink("first", "second"),
                Entry.symlink("second", "../../outside"),
                Entry.file("first/payload", "owned")));
            try {
                new SafeTarExtractor(1024 * 1024, 100).extractXz(archive, dir.resolve("root"));
                fail("escaping symlink must be rejected");
            } catch (IOException expected) { }
            assertFalse(Files.exists(outside));
        } finally { AtomicRootfsActivator.deleteTree(dir); }
    }

    @Test public void supportsDebianStyleHardLinks() throws Exception {
        Path dir = Files.createTempDirectory("extract-hardlink");
        try {
            extract(dir,
                Entry.hardlink("usr/bin/tool-copy", "usr/bin/tool"),
                Entry.file("usr/bin/tool", "binary"));
            Path original = dir.resolve("root/usr/bin/tool");
            Path linked = dir.resolve("root/usr/bin/tool-copy");
            assertTrue(Files.isSameFile(original, linked));
            assertEquals("binary", new String(Files.readAllBytes(linked), StandardCharsets.UTF_8));
        } finally { AtomicRootfsActivator.deleteTree(dir); }
    }

    @Test public void rejectsHardLinkTargetOutsideRoot() throws Exception {
        Path dir = Files.createTempDirectory("extract-hardlink-escape");
        try {
            Path archive = dir.resolve("malicious.tar.xz");
            Files.write(archive, archive(Entry.hardlink("root-owned", "../../outside")));
            try {
                new SafeTarExtractor(1024 * 1024, 100).extractXz(archive, dir.resolve("root"));
                fail("escaping hard link must be rejected");
            } catch (IOException expected) { }
        } finally { AtomicRootfsActivator.deleteTree(dir); }
    }

    private static final class Entry {
        static final int FILE=0, SYMLINK=1, HARDLINK=2;
        final String name, target;
        final int type;
        final byte[] data;
        private Entry(String n, String t, int k, byte[] d) { name=n;target=t;type=k;data=d; }
        static Entry file(String n, String value) { return new Entry(n, null, FILE, value.getBytes(StandardCharsets.UTF_8)); }
        static Entry symlink(String n, String target) { return new Entry(n, target, SYMLINK, new byte[0]); }
        static Entry hardlink(String n, String target) { return new Entry(n, target, HARDLINK, new byte[0]); }
    }
}
