package com.opendeck.app;

/**
 * Pinned PRoot runtime artifacts, taken from the official Termux stable
 * repository index (aarch64). PRoot is the unprivileged user-space
 * "chroot-like" engine that executes the Kali ARM64 rootfs; the app
 * downloads and verifies these exactly like the Kali ISO identities in
 * {@link KaliIso}.
 *
 * The .deb packages are extracted by {@link ProotInstaller}: proot
 * (binary), loader (PROOT_LOADER), libtalloc.so.2 and libandroid-shmem.so
 * (LD_LIBRARY_PATH). Verify all pins against the Termux Packages index
 * when upgrading.
 */
public final class ProotArtifacts {
    public static final String REPO = "https://packages.termux.dev/apt/termux-main/";
    public static final String PROOT_URL = REPO + "pool/main/p/proot/proot_5.1.107.106_aarch64.deb";
    public static final String PROOT_SHA256 = "0ac16044ed235e085e9f18ad834ae96220ef46d60a81449b60a65aa18de7c5fa";
    public static final String LIBTALLOC_URL = REPO + "pool/main/libt/libtalloc/libtalloc_2.6.0_aarch64.deb";
    public static final String LIBTALLOC_SHA256 = "9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d";
    public static final String LIBANDROID_SHMEM_URL = REPO + "pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb";
    public static final String LIBANDROID_SHMEM_SHA256 = "0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6";
    /** Hard cap for a single package download (largest deb is ~124 KiB). */
    public static final long MAX_PACKAGE_BYTES = 5 * 1024 * 1024;
    private ProotArtifacts() {}
}
