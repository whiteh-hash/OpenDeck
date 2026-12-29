package com.opendeck.app;

/** Pinned official Kali 2026.4 Live ARM64 ISO and torrent identity. */
public final class KaliIso {
    public static final String FILE_NAME = "kali-linux-2026.4-live-arm64.iso";
    public static final String SHA256 = "2056cc27d995ea16cd9ce8924f6c5282ed2db117c267fb866eb8b6233bb6ec2b";
    public static final String ISO_URL = "https://kali.download/base-images/kali-2026.4/" + FILE_NAME;
    public static final String TORRENT_FILE_NAME = FILE_NAME + ".torrent";
    public static final String TORRENT_URL = "https://kali.download/base-images/kali-2026.4/" + TORRENT_FILE_NAME;
    public static final String TORRENT_SHA256 = "7550ea7ae44b8da745cc856415c15119577c0c816e2233d442766b426155d5f9";
    public static final long ISO_BYTES = 4291895296L;
    private KaliIso() {}
}
