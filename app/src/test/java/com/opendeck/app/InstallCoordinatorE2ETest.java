package com.opendeck.app;

import org.junit.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.net.URI;
import java.util.EnumSet;
import static org.junit.Assert.*;

public class InstallCoordinatorE2ETest {
    private static byte[] fakeArm64Elf() {
        byte[] bytes = new byte[64];
        bytes[0] = 0x7f; bytes[1] = 'E'; bytes[2] = 'L'; bytes[3] = 'F';
        bytes[4] = 2; bytes[5] = 1; bytes[6] = 1;
        bytes[18] = (byte) 183; bytes[19] = 0;
        return bytes;
    }

    private static void command(String... args) throws Exception {
        Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readAllBytes();
        int status = process.waitFor();
        assertEquals("Command failed (" + String.join(" ", args) + "):\n"
                + new String(output, StandardCharsets.UTF_8), 0, status);
    }

    private static Path makeLiveIso(Path temp) throws Exception {
        Path rootfs = Files.createDirectories(temp.resolve("synthetic-kali-rootfs"));
        byte[] elf = fakeArm64Elf();
        for (String name : new String[]{"bin/sh", "usr/bin/env", "usr/bin/dpkg"}) {
            Path file = rootfs.resolve(name);
            Files.createDirectories(file.getParent());
            Files.write(file, elf);
            Files.setPosixFilePermissions(file, EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
                    PosixFilePermission.OTHERS_EXECUTE));
        }
        Path squash = temp.resolve("filesystem.squashfs");
        command("mksquashfs", rootfs.toString(), squash.toString(),
                "-noappend", "-no-progress", "-comp", "gzip", "-b", "131072");
        Path isoRoot = Files.createDirectories(temp.resolve("iso-root/live"));
        Files.copy(squash, isoRoot.resolve("filesystem.squashfs"));
        Path iso = temp.resolve("kali-live-arm64.iso");
        command("xorriso", "-as", "mkisofs", "-quiet", "-R", "-J",
                "-o", iso.toString(), temp.resolve("iso-root").toString());
        return iso;
    }

    private static String sha256(Path file) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        StringBuilder out = new StringBuilder();
        for (byte value : digest) out.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return out.toString();
    }

    @Test public void installDownloadsIsoReadsLiveSquashfsValidatesAndActivates() throws Exception {
        Path temp = Files.createTempDirectory("opendeck-iso-install-e2e");
        try {
            Path iso = makeLiveIso(temp);
            RootfsLayout layout = new RootfsLayout(temp.resolve("app-data"));
            ArtifactSource localSource = (manifest, destination, observer) -> {
                Files.createDirectories(destination.getParent());
                Files.copy(iso, destination, StandardCopyOption.REPLACE_EXISTING);
                if (observer != null) observer.onProgress(Files.size(iso), Files.size(iso));
                return destination;
            };
            RootfsManifest manifest = new RootfsManifest(
                    URI.create("https://unit.test/kali-live-arm64.iso"), sha256(iso), Files.size(iso));
            InstallCoordinator coordinator = new InstallCoordinator(layout, localSource, Architecture.ARM64);
            java.util.List<InstallProgress> events = new java.util.ArrayList<>();
            InstallResult result = coordinator.install(new InstallPlan(manifest), events::add);

            assertTrue(Files.isExecutable(result.rootfs.resolve("bin/sh")));
            assertTrue(Files.isRegularFile(result.rootfs.resolve("usr/bin/dpkg")));
            assertEquals(InstallState.READY, new InstallJournal(layout.journal).read());
            assertTrue(events.stream().anyMatch(e -> e.state == InstallState.VERIFYING));
            assertTrue(events.stream().anyMatch(e -> e.state == InstallState.EXTRACTING));
            assertTrue(events.stream().anyMatch(e -> e.state == InstallState.ACTIVATING));
            assertTrue("ISO should be retained as the downloaded source",
                    Files.isRegularFile(layout.downloads.resolve("kali-live-arm64.iso")));
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }
    @Test public void installReusesVerifiedDownloadedIsoWhenRootfsIsReinstalled() throws Exception {
        Path temp = Files.createTempDirectory("opendeck-iso-reinstall");
        try {
            Path iso = makeLiveIso(temp);
            RootfsLayout layout = new RootfsLayout(temp.resolve("app-data"));
            String digest = sha256(iso);
            RootfsManifest manifest = new RootfsManifest(
                    URI.create("https://unit.test/kali-live-arm64.iso"), digest, Files.size(iso));
            java.util.concurrent.atomic.AtomicInteger downloads = new java.util.concurrent.atomic.AtomicInteger();
            ArtifactSource localSource = (ignored, destination, observer) -> {
                downloads.incrementAndGet();
                Files.createDirectories(destination.getParent());
                Files.copy(iso, destination, StandardCopyOption.REPLACE_EXISTING);
                if (observer != null) observer.onProgress(Files.size(iso), Files.size(iso));
                return destination;
            };
            InstallCoordinator coordinator = new InstallCoordinator(layout, localSource, Architecture.ARM64);
            InstallPlan plan = new InstallPlan(manifest);
            coordinator.install(plan, null);
            assertEquals("first installation must download once", 1, downloads.get());

            // Simulate removing only the installed rootfs. The downloaded source stays.
            AtomicRootfsActivator.deleteTree(layout.current);
            AtomicRootfsActivator.deleteTree(layout.backup);
            coordinator.install(plan, null);

            assertEquals("reinstall must reuse the verified ISO", 1, downloads.get());
            assertTrue(Files.isRegularFile(layout.downloads.resolve("kali-live-arm64.iso")));
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }

    @Test public void selectedIsoIsReadFromSeekableSourceWithoutCopyingItToDownloads() throws Exception {
        Path temp = Files.createTempDirectory("opendeck-selected-iso");
        try {
            Path iso = makeLiveIso(temp);
            RootfsLayout layout = new RootfsLayout(temp.resolve("private-app-data"));
            try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(iso, StandardOpenOption.READ)) {
                InstallResult result;
                try {
                    result = new InstallCoordinator(layout, new ArtifactDownloader(), Architecture.ARM64)
                            .installSelectedIso(ByteSource.of(channel), sha256(iso), null);
                } catch (IOException failure) {
                    throw new AssertionError("Selected ISO install failed: " + failure.getMessage(), failure);
                }
                assertTrue(Files.isExecutable(result.rootfs.resolve("bin/sh")));
                assertFalse("Selected ISO must not be copied into app downloads", Files.exists(layout.downloads.resolve("kali-live-arm64.iso")));
            }
        } finally {
            AtomicRootfsActivator.deleteTree(temp);
        }
    }

}
