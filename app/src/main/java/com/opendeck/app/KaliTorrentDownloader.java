package com.opendeck.app;

import org.libtorrent4j.SessionManager;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;
import org.libtorrent4j.AlertListener;
import org.libtorrent4j.alerts.Alert;
import org.libtorrent4j.alerts.TrackerErrorAlert;
import org.libtorrent4j.alerts.TrackerWarningAlert;
import org.libtorrent4j.alerts.TorrentErrorAlert;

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
        void onProgress(long completed, long total, long bytesPerSecond, int peers, int seeds, String torrentState, String trackerAlerts);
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
        StringBuilder alertLog = new StringBuilder();
        AlertListener alertListener = new AlertListener() {
            @Override public int[] types() { return null; }
            @Override public void alert(Alert<?> alert) {
                if (alert instanceof TrackerErrorAlert || alert instanceof TrackerWarningAlert ||
                        alert instanceof TorrentErrorAlert) {
                    synchronized (alertLog) {
                        String line = alert.what() + ": " + alert.message();
                        if (alertLog.length() > 6000) alertLog.delete(0, alertLog.length() - 6000);
                        alertLog.append(line).append('\n');
                    }
                }
            }
        };
        session.addListener(alertListener);
        try {
            SettingsPack settings = new SettingsPack();
            settings.setEnableDht(true);
            settings.setEnableLsd(false);
            session.start(new SessionParams(settings));
            long startedAt = System.nanoTime();
            long lastBytes = 0;
            long lastTime = startedAt;
            long lastReport = 0;
            long noPeersSince = startedAt;
            long noDataSince = startedAt;
            session.download(info, downloadDirectory.toFile());
            while (true) {
                checkCancelled();
                TorrentHandle handle = session.find(info.infoHash());
                long now = System.nanoTime();
                TorrentStatus status = null;
                long current = lastBytes;
                long rate = 0;
                int peers = 0, seeds = 0;
                String state = "ADDING_TORRENT";
                if (handle != null && handle.isValid()) {
                    active[0] = handle;
                    status = handle.status(true);
                    state = status.state().name();
                    if (status.errorCode().isError()) {
                        throw new IOException("BitTorrent error: " + status.errorCode().getMessage() + alertSnapshot(alertLog));
                    }
                    long elapsed = Math.max(1L, now - lastTime);
                    current = status.totalWantedDone();
                    rate = Math.max(0, status.downloadRate());
                    peers = status.numPeers();
                    seeds = status.numSeeds();
                    if (rate <= 0 && current > lastBytes) rate = (long) ((current - lastBytes) * 1_000_000_000d / elapsed);
                    if (current > lastBytes) noDataSince = now;
                    if (peers > 0) noPeersSince = 0;
                    else if (noPeersSince == 0) noPeersSince = now;
                    lastBytes = current;
                    lastTime = now;
                    if (observer != null && (now - lastReport >= 500_000_000L || status.isSeeding())) {
                        observer.onProgress(Math.min(KaliIso.ISO_BYTES, current), KaliIso.ISO_BYTES,
                                Math.max(0, rate), peers, seeds, state, alertSnapshot(alertLog));
                        lastReport = now;
                    }
                    if (status.isSeeding() || status.isFinished()) {
                        // Remove the torrent before returning: no seeding after completion.
                        session.remove(handle);
                        active[0] = null;
                        Path iso = locateIso(downloadDirectory);
                        if (Files.size(iso) != KaliIso.ISO_BYTES) {
                            throw new IOException("Torrent completed but ISO length is incorrect");
                        }
                        if (observer != null) observer.onProgress(KaliIso.ISO_BYTES, KaliIso.ISO_BYTES, 0,
                                peers, seeds, state, alertSnapshot(alertLog));
                        return iso;
                    }
                } else if (observer != null && now - lastReport >= 500_000_000L) {
                    observer.onProgress(Math.min(KaliIso.ISO_BYTES, lastBytes), KaliIso.ISO_BYTES, 0,
                            0, 0, state, alertSnapshot(alertLog));
                    lastReport = now;
                }
                String diagnostic = alertSnapshot(alertLog);
                if (noPeersSince != 0 && now - noPeersSince >= 60_000_000_000L) {
                    throw new IOException("No connected peers for 60 seconds. Tracker/DHT did not find peers." + diagnostic);
                }
                if (now - noDataSince >= 60_000_000_000L) {
                    throw new IOException("No download data received for 60 seconds." + diagnostic);
                }
                sleep(500);
            }
        } finally {
            session.removeListener(alertListener);
            // Removing a torrent without delete-files preserves partial pieces for resume.
            TorrentHandle handle = active[0];
            if (handle != null && handle.isValid()) {
                try { session.remove(handle); } catch (RuntimeException ignored) {}
            }
            session.stop();
        }
    }


    /**
     * Official HTTPS fallback used only when the torrent swarm has no peers.
     * The downloaded image is accepted only after exact length and SHA-256 checks.
     */
    public Path downloadOfficialHttps(Path downloadDirectory, Progress observer, String torrentDiagnostic) throws IOException {
        Files.createDirectories(downloadDirectory);
        Path destination = downloadDirectory.resolve(KaliIso.FILE_NAME);
        Path temporary = downloadDirectory.resolve(KaliIso.FILE_NAME + ".https.part");
        Files.deleteIfExists(destination);
        Files.deleteIfExists(temporary);

        HttpURLConnection connection = (HttpURLConnection) new URL(KaliIso.ISO_URL).openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "OpenDeck-Kali-Installer/1.0");
        long completed = 0;
        long lastBytes = 0;
        long lastTime = System.nanoTime();
        long lastReport = 0;
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("Official Kali HTTPS server returned HTTP " + code);
            }
            long declared = connection.getContentLengthLong();
            if (declared >= 0 && declared != KaliIso.ISO_BYTES) {
                throw new IOException("Official HTTPS ISO length mismatch: expected " +
                        KaliIso.ISO_BYTES + " bytes, server declared " + declared);
            }
            try (InputStream in = connection.getInputStream();
                 java.io.OutputStream out = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[1024 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    checkCancelled();
                    completed += n;
                    if (completed > KaliIso.ISO_BYTES) {
                        throw new IOException("Official HTTPS ISO exceeds expected size");
                    }
                    out.write(buffer, 0, n);
                    long now = System.nanoTime();
                    if (observer != null && now - lastReport >= 500_000_000L) {
                        long elapsed = Math.max(1L, now - lastTime);
                        long speed = Math.max(0L, (long) ((completed - lastBytes) * 1_000_000_000d / elapsed));
                        observer.onProgress(completed, KaliIso.ISO_BYTES, speed, 0, 0,
                                "HTTPS_FALLBACK", "BitTorrent unavailable: " + torrentDiagnostic);
                        lastBytes = completed;
                        lastTime = now;
                        lastReport = now;
                    }
                }
            }
            if (completed != KaliIso.ISO_BYTES) {
                throw new IOException("Official HTTPS ISO length mismatch: expected " +
                        KaliIso.ISO_BYTES + " bytes, received " + completed);
            }
            String actual = sha256(temporary);
            if (!KaliIso.SHA256.equalsIgnoreCase(actual)) {
                throw new IOException("Official Kali HTTPS ISO SHA-256 mismatch: " + actual);
            }
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            if (observer != null) {
                observer.onProgress(KaliIso.ISO_BYTES, KaliIso.ISO_BYTES, 0, 0, 0,
                        "HTTPS_VERIFIED", "BitTorrent unavailable: " + torrentDiagnostic);
            }
            return destination;
        } finally {
            connection.disconnect();
            Files.deleteIfExists(temporary);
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

    private static String alertSnapshot(StringBuilder log) {
        synchronized (log) {
            return log.length() == 0 ? "\nTracker alerts: none received yet."
                    : "\nTracker/libtorrent alerts:\n" + log.toString();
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
