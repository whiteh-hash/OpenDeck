package com.opendeck.app;

import org.junit.Test;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.XZOutputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

public class SafeTarHardLinkFallbackTest {
    private static byte[] archive() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (XZOutputStream xz = new XZOutputStream(bytes, new LZMA2Options());
             TarArchiveOutputStream tar = new TarArchiveOutputStream(xz)) {
            TarArchiveEntry file = new TarArchiveEntry("usr/bin/tool");
            byte[] payload = "fallback-copy".getBytes(StandardCharsets.UTF_8);
            file.setSize(payload.length);
            file.setMode(0755);
            tar.putArchiveEntry(file);
            tar.write(payload);
            tar.closeArchiveEntry();
            TarArchiveEntry link = new TarArchiveEntry("usr/bin/tool-copy", (byte) 49);
            link.setLinkName("usr/bin/tool");
            tar.putArchiveEntry(link);
            tar.closeArchiveEntry();
            tar.finish();
        }
        return bytes.toByteArray();
    }

    @Test public void copiesHardLinkWhenCreateLinkFailsAndCountsCopiedBytes() throws Exception {
        Path temp = Files.createTempDirectory("hardlink-copy-fallback");
        try {
            Path archive = temp.resolve("rootfs.tar.xz");
            Files.write(archive, archive());
            Path root = temp.resolve("root");
            SafeTarExtractor extractor = new SafeTarExtractor(1024, 100,
                    (link, target) -> { throw new IOException("simulated unsupported hard links"); });
            extractor.extractXz(archive, root);
            Path original = root.resolve("usr/bin/tool");
            Path copy = root.resolve("usr/bin/tool-copy");
            assertEquals("fallback-copy", new String(Files.readAllBytes(copy), StandardCharsets.UTF_8));
            assertFalse("fallback must copy, not alias the inode", Files.isSameFile(original, copy));
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }

    @Test public void rejectsHardLinkFallbackWhenCopyWouldExceedExpandedByteLimit() throws Exception {
        Path temp = Files.createTempDirectory("hardlink-copy-limit");
        try {
            Path archive = temp.resolve("rootfs.tar.xz");
            Files.write(archive, archive());
            Path root = temp.resolve("root");
            SafeTarExtractor extractor = new SafeTarExtractor(20, 100,
                    (link, target) -> { throw new IOException("simulated unsupported hard links"); });
            try {
                extractor.extractXz(archive, root);
                fail("copying a hard link must count against expanded byte limit");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("size limit"));
            }
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }
}
