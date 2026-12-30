package com.opendeck.app;

/** Pinned official Kali 2026.4 Live ARM64 ISO and torrent identity. */
public final class KaliIso {
    public static final String FILE_NAME = "kali-linux-2026.4-live-arm64.iso";
    public static final String SHA256 = "2056cc27d995ea16cd9ce8924f6c5282ed2db117c267fb866eb8b6233bb6ec2b";
    public static final String TORRENT_FILE_NAME = FILE_NAME + ".torrent";
    public static final String TORRENT_URL = "https://kali.download/base-images/kali-2026.4/" + TORRENT_FILE_NAME;
    public static final String TORRENT_SHA256 = "7550ea7ae44b8da745cc856415c15119577c0c816e2233d442766b426155d5f9";
    public static final long ISO_BYTES = 4291895296L;
    /**
     * Measured on-disk footprint of the extracted rootfs of the pinned ISO: the sum of
     * every regular file size inside live/filesystem.squashfs (12.31 GiB logical,
     * 3.31:1 xz ratio), rounded up to 4 KiB blocks per file, plus 4 KiB per directory
     * and per-inode overhead. Update together with the other pins whenever the
     * pinned release changes; the installer refuses a different ISO by SHA-256.
     */
    public static final long ROOTFS_ON_DISK_BYTES = 14283630080L;
    /**
     * Announce endpoints for bittorrent.kali.org. The first two are embedded in the
     * pinned official .torrent (announce + announce-list); the https and udp entries
     * are supplementary mirrors of the same announce host, applied alongside them for
     * networks where plain HTTP or UDP announce works better.
     * libtorrent4j 2.1.0-38/39 does not apply a torrent file's trackers when it is added
     * through SessionManager.download() (upstream issue #304, "Trackers are missing after
     * adding a torrent"): the torrent is added tracker-less and peers can only be found
     * through DHT. The installer therefore pins them here, exactly like the pinned
     * SHA-256 identities, and applies them explicitly after adding the torrent.
     */
    public static final String[] TORRENT_TRACKERS = {
            "http://bittorrent.kali.org/announce",
            "https://bittorrent.kali.org/announce",
            "http://bittorrent.kali.org:6969/announce",
            "udp://bittorrent.kali.org:6969",
    };
    private KaliIso() {}
}