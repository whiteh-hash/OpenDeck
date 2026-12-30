package com.opendeck.app;

import org.apache.commons.compress.archivers.ar.ArArchiveEntry;
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Installs the pinned PRoot engine (binary, loader and its shared
 * libraries) under {@code <files>/kali/native}. The .deb packages are
 * verified with their pinned SHA-256 before extraction and only the four
 * known-safe entries are mapped into the destination tree, so a
 * compromised mirror can neither tamper nor place unexpected files.
 */
public final class ProotInstaller {
    public interface Progress { void onStatus(String stage); }

    /** Returns the installed proot executable path, installing it if needed. */
    public static Path ensureInstalled(Path nativeDirectory, Progress progress) throws IOException {
        Path proot = nativeDirectory.resolve("bin/proot");
        if (isInstalled(nativeDirectory)) return proot;
        Files.createDirectories(nativeDirectory);
        Path downloads = nativeDirectory.resolve(".packages");
        AtomicRootfsActivator.deleteTree(downloads);
        Files.createDirectories(downloads);
        try {
            if (progress != null) progress.onStatus("Downloading PRoot runtime");
            downloadVerified(ProotArtifacts.PROOT_URL, ProotArtifacts.PROOT_SHA256, downloads.resolve("proot.deb"));
            if (progress != null) progress.onStatus("Downloading PRoot libraries");
            downloadVerified(ProotArtifacts.LIBTALLOC_URL, ProotArtifacts.LIBTALLOC_SHA256, downloads.resolve("libtalloc.deb"));
            downloadVerified(ProotArtifacts.LIBANDROID_SHMEM_URL, ProotArtifacts.LIBANDROID_SHMEM_SHA256, downloads.resolve("libandroid-shmem.deb"));
            if (progress != null) progress.onStatus("Installing PRoot runtime");
            extractMapping(downloads.resolve("proot.deb"), mappings(nativeDirectory,
                    "usr/bin/proot", "bin/proot",
                    "usr/libexec/proot/loader", "libexec/loader"));
            extractMapping(downloads.resolve("libtalloc.deb"), mappings(nativeDirectory,
                    "usr/lib/libtalloc.so.2.6.0", "lib/libtalloc.so.2"));
            extractMapping(downloads.resolve("libandroid-shmem.deb"), mappings(nativeDirectory,
                    "usr/lib/libandroid-shmem.so", "lib/libandroid-shmem.so"));
            markExecutable(proot);
            markExecutable(nativeDirectory.resolve("libexec/loader"));
            if (!isInstalled(nativeDirectory)) {
                throw new IOException("PRoot package did not contain the expected runtime files");
            }
            return proot;
        } finally {
            AtomicRootfsActivator.deleteTree(downloads);
        }
    }

    public static boolean isInstalled(Path nativeDirectory) {
        return Files.isRegularFile(nativeDirectory.resolve("bin/proot"))
                && Files.isExecutable(nativeDirectory.resolve("bin/proot"))
                && Files.isRegularFile(nativeDirectory.resolve("libexec/loader"))
                && Files.isRegularFile(nativeDirectory.resolve("lib/libtalloc.so.2"))
                && Files.isRegularFile(nativeDirectory.resolve("lib/libandroid-shmem.so"));
    }

    /**
     * Environment the PRoot process itself needs before it enters the guest:
     * library path for libtalloc/libandroid-shmem, explicit loader location
     * (the compiled-in path points at Termux) and compatibility switches.
     */
    public static Map<String, String> hostEnvironment(Path nativeDirectory, Path cacheDirectory) {
        Map<String, String> env = new HashMap<>();
        env.put("LD_LIBRARY_PATH", nativeDirectory.resolve("lib").toString());
        env.put("PROOT_LOADER", nativeDirectory.resolve("libexec/loader").toString());
        // Seccomp support is the most common native crash/workaround on Android kernels.
        env.put("PROOT_NO_SECCOMP", "1");
        env.put("PROOT_DONT_POLLUTE_ROOTFS", "1");
        if (cacheDirectory != null) env.put("PROOT_TMP_DIR", cacheDirectory.toString());
        return env;
    }

    private static Map<String, String> mappings(Path nativeDirectory, String... pairs) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        for (String relative : map.values()) {
            Path target = nativeDirectory.resolve(relative).normalize();
            if (!target.startsWith(nativeDirectory.toAbsolutePath().normalize())) {
                throw new IllegalArgumentException("Refusing to extract outside the runtime directory: " + relative);
            }
        }
        return map;
    }

    /** Streams the data.tar.xz member of a .deb and copies only mapped entries. */
    private static void extractMapping(Path deb, Map<String, String> mapping) throws IOException {
        if (mapping.isEmpty()) return;
        // Packages are staged in <native>/.packages/, so the destination root is the parent.
        Path root = deb.getParent().getParent();
        if (root == null || !Files.isDirectory(root)) {
            throw new IOException("PRoot runtime directory disappeared during installation");
        }
        Path rootNormalized = root.toAbsolutePath().normalize();
        boolean foundData = false;
        try (ArArchiveInputStream archive = new ArArchiveInputStream(Files.newInputStream(deb))) {
            ArArchiveEntry entry;
            while ((entry = archive.getNextEntry()) != null) {
                // .deb members carry a conventional trailing '/' (e.g. "data.tar.xz/").
                String arName = entry.getName();
                if (arName.endsWith("/")) arName = arName.substring(0, arName.length() - 1);
                if (!"data.tar.xz".equals(arName)) continue;
                foundData = true;
                try (TarArchiveInputStream tar = new TarArchiveInputStream(new XZCompressorInputStream(archive))) {
                    TarArchiveEntry member;
                    while ((member = tar.getNextEntry()) != null) {
                        String name = member.getName();
                        if (name.startsWith("./")) name = name.substring(2);
                        for (Map.Entry<String, String> mapped : mapping.entrySet()) {
                            if (name.endsWith(mapped.getKey())) {
                                Path destination = rootNormalized.resolve(mapped.getValue()).normalize();
                                if (!destination.startsWith(rootNormalized)) {
                                    throw new IOException("Refusing unsafe extraction path: " + name);
                                }
                                Files.createDirectories(destination.getParent());
                                Files.copy(tar, destination, StandardCopyOption.REPLACE_EXISTING);
                            }
                        }
                    }
                }
                break;
            }
        }
        if (!foundData) throw new IOException("PRoot package is missing data.tar.xz");
    }

    private static void markExecutable(Path file) throws IOException {
        Files.setPosixFilePermissions(file, Set.of(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
    }

    private static void downloadVerified(String url, String expectedSha256, Path destination) throws IOException {
        Files.deleteIfExists(destination);
        Path temporary = destination.resolveSibling(destination.getFileName() + ".part");
        Files.deleteIfExists(temporary);
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "OpenDeck-PRoot-Installer/1.0");
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("PRoot package server returned HTTP " + code);
            try (InputStream in = connection.getInputStream();
                 java.io.OutputStream out = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                long total = 0;
                while ((read = in.read(buffer)) != -1) {
                    checkCancelled();
                    total += read;
                    if (total > ProotArtifacts.MAX_PACKAGE_BYTES) throw new IOException("PRoot package exceeds size limit");
                    out.write(buffer, 0, read);
                }
            }
            String actual = sha256(temporary);
            if (!expectedSha256.equalsIgnoreCase(actual)) {
                throw new IOException("PRoot package SHA-256 mismatch: " + actual);
            }
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            connection.disconnect();
            Files.deleteIfExists(temporary);
        }
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            StringBuilder out = new StringBuilder(64);
            for (byte b : digest.digest()) out.append(String.format(Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("PRoot installation cancelled");
    }
}
