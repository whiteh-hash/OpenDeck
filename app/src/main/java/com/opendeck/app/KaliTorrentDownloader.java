package com.opendeck.app;

import org.libtorrent4j.AnnounceEntry;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;
import org.libtorrent4j.AlertListener;
import org.libtorrent4j.alerts.Alert;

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
import java.util.Arrays;
import java.util.Locale;

/** Resumable official Kali Live ARM64 torrent download. */
public final class KaliTorrentDownloader {
    public interface Progress {
        void onProgress(long completed, long total, long bytesPerSecond, int peers, int seeds, String torrentState, String trackerAlerts);
    }

    private static final int MAX_TORRENT_BYTES = 2 * 1024 * 1024;
    /** Abort (instead of looping forever) when the swarm is unreachable. */
    private static final long NO_PEERS_LIMIT_NANOS = 10 * 60_000_000_000L;
    private static final long NO_DATA_LIMIT_NANOS = 30 * 60_000_000_000L;
    private static final long PROGRESS_INTERVAL_NANOS = 500_000_000L;
    private static final long SNAPSHOT_INTERVAL_NANOS = 2_500_000_000L;
    private static final long STALL_REPORT_INTERVAL_NANOS = 15_000_000_000L;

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

        // logging=false keeps the alert mask without the per-peer/dht log spam: the
        // tracker, state and error alerts needed to diagnose a stalled download remain.
        SessionManager session = new SessionManager(false);
        TorrentHandle[] active = new TorrentHandle[1];
        StringBuilder alertLog = new StringBuilder();
        AlertListener alertListener = new AlertListener() {
            @Override public int[] types() { return null; }
            @Override public void alert(Alert<?> alert) {
                appendAlert(alertLog, alert.what() + ": " + alert.message());
            }
        };
        session.addListener(alertListener);
        try {
            SettingsPack settings = new SettingsPack();
            settings.setEnableDht(true);
            settings.setEnableLsd(true);
            // Dual-stack listen sockets: mobile networks are frequently IPv6-only.
            settings.listenInterfaces("0.0.0.0:0,[::]:0");
            settings.setDhtBootstrapNodes("dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,router.bt.ouinet.work:6881");
            SessionParams params = new SessionParams(settings);
            // POSIX disk I/O: the default mmap backend aborts natively on Android 15
            // FUSE-backed storage (libtorrent4j issue #317, fixed by setPosixDiskIO()).
            params.setPosixDiskIO();
            session.start(params);
            appendAlert(alertLog, "OpenDeck network diagnostics: listen_interfaces=" + settings.listenInterfaces()
                    + "; DHT enabled=" + settings.isEnableDht() + "; DHT running=" + session.isDhtRunning()
                    + "; DHT bootstrap=" + settings.getDhtBootstrapNodes()
                    + "; disk I/O=posix; trackers pinned=" + KaliIso.TORRENT_TRACKERS.length);
            long startedAt = System.nanoTime();
            long lastBytes = 0;
            long lastTime = startedAt;
            long lastReport = 0;
            long noPeersSince = startedAt;
            long noDataSince = startedAt;
            long lastStallReport = 0;
            long lastSnapshot = 0;
            String cachedSnapshot = "";
            boolean loggedTorrentConfig = false;
            session.download(info, downloadDirectory.toFile());
            // CRITICAL FIX (issue #304): apply the trackers embedded in the .torrent
            // explicitly; SessionManager.download() drops them, leaving DHT as the only
            // peer source, which fails on NAT/mobile networks where the download stalls
            // forever with zero peers.
            applyPinnedTrackers(session, info, alertLog);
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
                    if (!loggedTorrentConfig) {
                        java.util.List<String> trackerUrls = new java.util.ArrayList<>();
                        for (AnnounceEntry tracker : handle.trackers()) {
                            trackerUrls.add(tracker.url() + " [tier=" + tracker.tier() + "]");
                        }
                        appendAlert(alertLog, "Torrent metadata: name=" + info.name() + "; private=" + info.isPrivate()
                                + "; info_hash=" + info.infoHash() + "; trackers=" + trackerUrls);
                        loggedTorrentConfig = true;
                    }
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
                    if (now - lastSnapshot >= SNAPSHOT_INTERVAL_NANOS) {
                        cachedSnapshot = alertSnapshot(alertLog);
                        lastSnapshot = now;
                    }
                    if (observer != null && (now - lastReport >= PROGRESS_INTERVAL_NANOS || status.isSeeding())) {
                        observer.onProgress(Math.min(KaliIso.ISO_BYTES, current), KaliIso.ISO_BYTES,
                                Math.max(0, rate), peers, seeds, state, cachedSnapshot);
                        lastReport = now;
                    }
                    if (status.isSeeding() || status.isFinished()) {
                        // Flush every buffered block to disk before unhooking the torrent:
                        // the caller verifies the file's SHA-256 immediately afterwards.
                        try { handle.flushCache(); } catch (RuntimeException ignored) {}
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
                } else if (observer != null && now - lastReport >= PROGRESS_INTERVAL_NANOS) {
                    observer.onProgress(Math.min(KaliIso.ISO_BYTES, lastBytes), KaliIso.ISO_BYTES, 0,
                            0, 0, state, cachedSnapshot);
                    lastReport = now;
                }
                if (now - noPeersSince >= NO_PEERS_LIMIT_NANOS && noPeersSince != 0) {
                    throw new IOException("No BitTorrent peers found for 10 minutes. The Kali tracker could not be "
                            + "reached and DHT did not produce peers on this network.\nTry again on a different "
                            + "network (Wi-Fi) or install manually with 'Elegir ISO'."
                            + alertSnapshot(alertLog));
                }
                if (now - noDataSince >= NO_DATA_LIMIT_NANOS) {
                    throw new IOException("No download data for 30 minutes with peers connected. The swarm is not "
                            + "transferring; retry later or install manually with 'Elegir ISO'."
                            + alertSnapshot(alertLog));
                }
                if (observer != null && now - lastStallReport >= STALL_REPORT_INTERVAL_NANOS
                        && ((noPeersSince != 0 && now - noPeersSince >= 60_000_000_000L)
                        || now - noDataSince >= 60_000_000_000L)) {
                    String diagnostic = alertSnapshot(alertLog);
                    String warning = (noPeersSince != 0 && now - noPeersSince >= 60_000_000_000L)
                            ? "WARNING: no connected peers for 60+ seconds; continuing discovery."
                            : "WARNING: no download data for 60+ seconds; continuing discovery.";
                    observer.onProgress(Math.min(KaliIso.ISO_BYTES, lastBytes), KaliIso.ISO_BYTES, 0,
                            peers, seeds, state, diagnostic + "\n" + warning
                            + "\nListen endpoints: " + session.listenEndpoints()
                            + "; configured listen interfaces: " + settings.listenInterfaces()
                            + "; DHT running: " + session.isDhtRunning());
                    lastStallReport = now;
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
            try { session.stop(); } catch (RuntimeException ignored) {}
        }
    }

    /**
     * Applies the trackers of the pinned official .torrent to the added torrent.
     * Waits for the asynchronous add to surface a handle, then registers each
     * official tracker; libtorrent starts announcing within seconds.
     */
    private static void applyPinnedTrackers(SessionManager session, TorrentInfo info, StringBuilder alertLog)
            throws InterruptedIOException {
        for (int attempt = 0; attempt < 40; attempt++) {
            TorrentHandle handle = session.find(info.infoHash());
            if (handle != null && handle.isValid()) {
                int applied = 0;
                for (String url : KaliIso.TORRENT_TRACKERS) {
                    try {
                        // Adding the tracker triggers an immediate announce (event=started)
                        // and peers arrive from the tracker within seconds.
                        handle.addTracker(new AnnounceEntry(url));
                        applied++;
                    } catch (RuntimeException e) {
                        appendAlert(alertLog, "Could not apply tracker " + url + ": " + e);
                    }
                }
                appendAlert(alertLog, "Applied " + applied + " official Kali trackers: "
                        + Arrays.toString(KaliIso.TORRENT_TRACKERS));
                return;
            }
            sleep(250);
        }
        appendAlert(alertLog, "WARNING: torrent handle never appeared; trackers could not be applied");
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

    private static void appendAlert(StringBuilder log, String line) {
        synchronized (log) {
            if (log.length() > 10000) log.delete(0, log.length() - 10000);
            log.append(System.currentTimeMillis()).append(" ").append(line).append('\n');
        }
    }

    private static String alertSnapshot(StringBuilder log) {
        synchronized (log) {
            return log.length() == 0 ? "\nNo libtorrent alerts received yet."
                    : "\nLibtorrent diagnostics and alerts:\n" + log.toString();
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