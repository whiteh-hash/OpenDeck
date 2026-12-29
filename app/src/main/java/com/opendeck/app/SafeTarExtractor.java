package com.opendeck.app;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.tukaani.xz.XZInputStream;

/**
 * Extracts a Debian/Kali-style tar.xz into a fresh staging directory.
 *
 * Regular files and directories are materialized first. Hard links and
 * symbolic links are deferred until all regular paths have been written, so
 * an archive-created link can never redirect a later extraction write.
 */
public final class SafeTarExtractor {
    private final long maxBytes;
    private final int maxEntries;
    private final HardLinkCreator hardLinkCreator;

    interface HardLinkCreator {
        void create(Path link, Path target) throws IOException;
    }

    public SafeTarExtractor(long bytes, int entries) {
        this(bytes, entries, Files::createLink);
    }

    SafeTarExtractor(long bytes, int entries, HardLinkCreator creator) {
        if (bytes <= 0 || entries <= 0) throw new IllegalArgumentException();
        if (creator == null) throw new IllegalArgumentException("creator");
        maxBytes = bytes;
        maxEntries = entries;
        hardLinkCreator = creator;
    }

    public void extractXz(Path archive, Path destination) throws IOException {
        Path root = destination.toAbsolutePath().normalize();
        Files.createDirectories(root);
        if (Files.isSymbolicLink(root)) throw new IOException("Extraction root must not be a symlink");

        long written = 0;
        int count = 0;
        List<LinkEntry> hardLinks = new ArrayList<>();
        List<LinkEntry> symbolicLinks = new ArrayList<>();

        try (InputStream raw = new BufferedInputStream(Files.newInputStream(archive));
             InputStream xz = new XZInputStream(raw);
             TarArchiveInputStream tar = new TarArchiveInputStream(xz)) {
            TarArchiveEntry entry;
            byte[] buffer = new byte[65536];
            while ((entry = tar.getNextTarEntry()) != null) {
                if (++count > maxEntries) throw new IOException("Archive entry limit exceeded");
                Path output = resolveEntry(root, entry.getName());

                if (entry.isSymbolicLink()) {
                    symbolicLinks.add(new LinkEntry(output, entry.getLinkName()));
                    continue;
                }
                if (entry.isLink()) {
                    hardLinks.add(new LinkEntry(output, entry.getLinkName()));
                    continue;
                }
                if (entry.isCharacterDevice() || entry.isBlockDevice() || entry.isFIFO()) {
                    throw new IOException("Unsupported special archive entry: " + entry.getName());
                }
                ensureNoSymlinkParents(root, output);
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                    continue;
                }
                if (!entry.isFile()) throw new IOException("Unsupported archive entry type: " + entry.getName());

                Files.createDirectories(output.getParent());
                ensureNoSymlinkParents(root, output);
                long fileBytes = 0;
                try (OutputStream stream = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE)) {
                    int read;
                    while ((read = tar.read(buffer)) != -1) {
                        fileBytes += read;
                        written += read;
                        if (written > maxBytes || fileBytes > entry.getSize()) {
                            throw new IOException("Expanded rootfs exceeds declared limits");
                        }
                        stream.write(buffer, 0, read);
                    }
                }
                if (fileBytes != entry.getSize()) throw new IOException("Truncated archive entry: " + entry.getName());
                if ((entry.getMode() & 0111) != 0) output.toFile().setExecutable(true, false);
            }
        }

        written = materializeHardLinks(root, hardLinks, written);
        materializeSymbolicLinks(root, symbolicLinks);
    }

    private static Path resolveEntry(Path root, String name) throws IOException {
        if (name == null || name.isEmpty() || name.startsWith("/") || name.indexOf('\\') >= 0) {
            throw new IOException("Unsafe archive path");
        }
        Path relative;
        try {
            relative = root.getFileSystem().getPath(name).normalize();
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid archive path", invalid);
        }
        if (relative.isAbsolute() || relative.getNameCount() == 0 || relative.startsWith("..")) {
            throw new IOException("Archive path traversal: " + name);
        }
        Path output = root.resolve(relative).normalize();
        if (!output.startsWith(root) || output.equals(root)) throw new IOException("Archive path traversal: " + name);
        return output;
    }

    private static void ensureNoSymlinkParents(Path root, Path output) throws IOException {
        Path parent = output.getParent();
        while (parent != null && parent.startsWith(root)) {
            if (Files.isSymbolicLink(parent)) throw new IOException("Archive path traverses a symbolic link");
            if (parent.equals(root)) break;
            parent = parent.getParent();
        }
        if (Files.isSymbolicLink(output)) throw new IOException("Archive entry would overwrite a symbolic link");
    }

    private static Path resolveLinkTarget(Path root, Path link, String target, boolean hardLink)
            throws IOException {
        if (target == null || target.isEmpty() || target.indexOf('\\') >= 0) {
            throw new IOException("Invalid archive link target");
        }
        Path targetPath;
        try {
            Path supplied = root.getFileSystem().getPath(target);
            if (hardLink || supplied.isAbsolute()) {
                targetPath = root.resolve(supplied.isAbsolute() ? root.getFileSystem().getPath(supplied.toString().substring(1)) : supplied);
            } else {
                targetPath = link.getParent().resolve(supplied);
            }
            targetPath = targetPath.normalize();
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid archive link target", invalid);
        }
        if (!targetPath.startsWith(root) || targetPath.equals(root)) {
            throw new IOException("Archive link escapes rootfs");
        }
        return targetPath;
    }

    private long materializeHardLinks(Path root, List<LinkEntry> links, long written) throws IOException {
        List<LinkEntry> pending = new ArrayList<>(links);
        boolean madeProgress;
        do {
            madeProgress = false;
            for (int i = 0; i < pending.size();) {
                LinkEntry link = pending.get(i);
                Path target = resolveLinkTarget(root, link.path, link.target, true);
                ensureNoSymlinkParents(root, link.path);
                ensureNoSymlinkParents(root, target);
                if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(link.path.getParent());
                    try {
                        hardLinkCreator.create(link.path, target);
                    } catch (IOException | UnsupportedOperationException | SecurityException linkFailure) {
                        long copyBytes = Files.size(target);
                        if (copyBytes > maxBytes - written) {
                            throw new IOException("Expanded rootfs exceeds size limit while copying hard link", linkFailure);
                        }
                        Files.copy(target, link.path, StandardCopyOption.COPY_ATTRIBUTES);
                        written += copyBytes;
                    }
                    pending.remove(i);
                    madeProgress = true;
                } else if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isSymbolicLink(target)) {
                    throw new IOException("Hard-link target is not a regular file");
                } else {
                    i++;
                }
            }
        } while (madeProgress && !pending.isEmpty());
        if (!pending.isEmpty()) throw new IOException("Unresolved or unsafe archive hard link: " + pending.get(0).target);
        return written;
    }

    private static void materializeSymbolicLinks(Path root, List<LinkEntry> links) throws IOException {
        for (LinkEntry link : links) {
            ensureNoSymlinkParents(root, link.path);
            Path target = resolveLinkTarget(root, link.path, link.target, false);
            Files.createDirectories(link.path.getParent());
            if (Files.exists(link.path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Archive link destination already exists: " + link.path);
            }
            Path relativeTarget = link.path.getParent().relativize(target);
            Files.createSymbolicLink(link.path, relativeTarget);
        }
    }

    private static final class LinkEntry {
        final Path path;
        final String target;
        LinkEntry(Path path, String target) { this.path = path; this.target = target; }
    }
}
