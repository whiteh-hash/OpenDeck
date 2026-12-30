package com.opendeck.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Map;
import java.util.Set;

/** Installs the {@link ShellLibrary} guest scripts under files/kali/scripts (mode 0755). */
public final class ScriptInstaller {
    public static Path ensureInstalled(Path scriptsDirectory) throws IOException {
        Files.createDirectories(scriptsDirectory);
        for (Map.Entry<String, String> script : ShellLibrary.scripts().entrySet()) {
            Path target = scriptsDirectory.resolve(script.getKey());
            if (!Files.isRegularFile(target) || !Files.isExecutable(target)) {
                Files.write(target, script.getValue().getBytes(StandardCharsets.UTF_8));
                Files.setPosixFilePermissions(target, permissions());
            }
        }
        return scriptsDirectory;
    }

    public static boolean isInstalled(Path scriptsDirectory) {
        for (String name : ShellLibrary.scripts().keySet()) {
            if (!Files.isExecutable(scriptsDirectory.resolve(name))) return false;
        }
        return true;
    }

    private static Set<PosixFilePermission> permissions() {
        return Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_READ,
                PosixFilePermission.GROUP_EXECUTE);
    }
}
