package com.opendeck.app;

import org.libtorrent4j.SessionManager;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Resumable official Kali Live ARM64 torrent download. */
public final class KaliTorrentDownloader {
    public interface Progress {
        void onProgress(long completed, long total, long bytesPerSecond);
    }

    private static final int MAX_TORRENT_BYTES = 2 * 1024 * 1024;

    public Path download(Path downloadDirectory, Progress observer) throws IOException {
        Files.createDirectories(downloadDirectory);
        Path torrentPath = downloadDirectory.resolve(KaliIso.TORRENT_FILE_NAME);
        obtainVerifiedTorrent(torrentPath);

        TorrentInfo info;
        try {
            info = new TorrentInfo(torrentPath.toFile());
        } catch (RuntimeException e) {
            throw new IOException("The official torrent file could not be decoded", e);
        }
        if (!info.isValid()) throw new IOException("The official Kali torrent is invalid");
        if (info.totalSize() != KaliIso.ISO_BYTES) {
            throw new IOException("Torrent ISO size mismatch: expected " + KaliIso.ISO_BYTES +
                    " bytes, metadata reports " + info.totalSize());
        }

        SessionManager session = new SessionManager();
        TorrentHandle[] active = new TorrentHandle[1];
        try {
            SettingsPack settings = new SettingsPack();
            settings.setEnableDht(false);
            settings.setEnableLsd(false);
            session.start(new SessionParams(settings));
            session.download(info, downloadDirectory.toFile());

            long lastBytes = 0;
            long lastTime = System.nanoTime();
            long lastReport = 0;
            while (true) {
                checkCancelled();
                TorrentHandle handle = session.find(info.infoHash());
                if (handle != null && handle.isValid()) {
                    active[0] = handle;
                    TorrentStatus status = handle.status(true);
                    if (status.errorCode().isError()) throw new IOException("BitTorrent error: " + status.errorCode().getMessage());
                    long now = System.nanoTime();
                    long elapsed = Math.max(1L, now - lastTime);
                    long current = status.totalWantedDone();
                    long rate = status.downloadRate();
                    if (rate <= 0 && current > lastBytes) {
                        rate = (long) ((current - lastBytes) * 1_000_000_000d / elapsed);
                    }
                    if (observer != null && (now - lastReport >= 500_000_000L || status.isSeeding())) {
                        observer.onProgress(Math.min(KaliIso.ISO_BYTES, current),
                                KaliIso.ISO_BYTES, Math.max(0, rate));
                        lastReport = now;
                    }
                    lastBytes = current;
                    lastTime = now;
                    if (status.isSeeding() || status.isFinished()) {
                        // Remove the torrent before returning: no seeding after completion.
                        session.remove(handle);
                        active[0] = null;
                        Path iso = locateIso(downloadDirectory);
                        if (Files.size(iso) != KaliIso.ISO_BYTES) {
                            throw new IOException("Torrent completed but ISO length is incorrect");
                        }
                        if (observer != null) observer.onProgress(KaliIso.ISO_BYTES, KaliIso.ISO_BYTES, 0);
                        return iso;
                    }
                }
                sleep(500);
            }
        } finally {
            // Removing a torrent without delete-files preserves partial pieces for resume.
            TorrentHandle handle = active[0];
            if (handle != null && handle.isValid()) {
                try { session.remove(handle); } catch (RuntimeException ignored) {}
            }
            session.stop();
        }
    }

    private static void obtainVerifiedTorrent(Path destination) throws IOException {
        if (Files.isRegularFile(destination) &&
                KaliIso.TORRENT_SHA256.equalsIgnoreCase(sha256(destination))) return;

        Files.deleteIfExists(destination);
        Path temporary = destination.resolveSibling(destination.getFileName() + ".part");
        Files.deleteIfExists(temporary);
        HttpURLConnection connection = (HttpURLConnection) new URL(KaliIso.TORRENT_URL).openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "OpenDeck-Kali-Installer/1.0");
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("Kali torrent server returned HTTP " + code);
            }
            long declared = connection.getContentLengthLong();
            if (declared > MAX_TORRENT_BYTES) throw new IOException("Torrent metadata exceeds size limit");
            try (InputStream in = connection.getInputStream();
                 java.io.OutputStream out = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[16 * 1024];
                int n;
                long total = 0;
                while ((n = in.read(buffer)) != -1) {
                    checkCancelled();
                    total += n;
                    if (total > MAX_TORRENT_BYTES) throw new IOException("Torrent metadata exceeds size limit");
                    out.write(buffer, 0, n);
                }
            }
            String actual = sha256(temporary);
            if (!KaliIso.TORRENT_SHA256.equalsIgnoreCase(actual)) {
                throw new IOException("Official torrent SHA-256 mismatch: " + actual);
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

    private static Path locateIso(Path directory) throws IOException {
        try (java.util.stream.Stream<Path> paths = Files.walk(directory)) {
            java.util.List<Path> matches = paths.filter(Files::isRegularFile)
                    .filter(p -> KaliIso.FILE_NAME.equals(p.getFileName().toString()))
                    .collect(java.util.stream.Collectors.toList());
            if (matches.size() != 1) {
                throw new IOException("Expected exactly one downloaded " + KaliIso.FILE_NAME +
                        " but found " + matches.size());
            }
            return matches.get(0);
        }
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[1024 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
            }
            StringBuilder out = new StringBuilder(64);
            for (byte b : digest.digest()) out.append(String.format(Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Kali torrent download cancelled");
    }

    private static void sleep(long millis) throws InterruptedIOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Kali torrent download cancelled");
        }
    }
}
