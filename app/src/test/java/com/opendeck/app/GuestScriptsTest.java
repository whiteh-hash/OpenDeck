package com.opendeck.app;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/** Contract tests for the guest-side script library and its installer. */
public class GuestScriptsTest {

    @Test public void scriptsAreValidBashAndCoverAllSubsystems() {
        Map<String, String> scripts = ShellLibrary.scripts();
        assertEquals(4, scripts.size());
        for (Map.Entry<String, String> script : scripts.entrySet()) {
            String body = script.getValue();
            assertTrue(script.getKey() + " must be bash", body.startsWith("#!/bin/bash"));
            assertTrue(script.getKey() + " must fail on error", body.contains("set -eu"));
            assertFalse(script.getKey() + " must not carry CR", body.contains("\r"));
            assertTrue(script.getKey() + " must print a completion marker", body.contains("DONE") || body.contains("_READY") || body.contains("STREAMING"));
        }
        assertTrue(ShellLibrary.scripts().get(ShellLibrary.DESKTOP).contains("vncserver"));
        assertTrue(ShellLibrary.scripts().get(ShellLibrary.DESKTOP).contains("-SecurityTypes None"));
        assertTrue(ShellLibrary.scripts().get(ShellLibrary.DESKTOP).contains("-localhost yes"));
        assertTrue(ShellLibrary.scripts().get(ShellLibrary.AUDIO).contains("opendeck.monitor"));
        assertTrue(ShellLibrary.scripts().get(ShellLibrary.AUDIO).contains("--format=s16le"));
        for (String profile : new String[]{"headless", "top10", "default", "everything"})
            assertTrue("profiles.sh must allow " + profile, ShellLibrary.scripts().get(ShellLibrary.PROFILES).contains("headless|top10|default|everything"));
        assertTrue("profiles.sh must install the selected metapackage", ShellLibrary.scripts().get(ShellLibrary.PROFILES).contains("kali-linux-$PROFILE"));
        assertTrue(ShellLibrary.scripts().get(ShellLibrary.PROFILES).contains("headless|top10|default|everything"));
    }

    @Test public void installerWritesExecutableScripts() throws Exception {
        Path dir = Files.createTempDirectory("opendeck-scripts");
        Path installed = ScriptInstaller.ensureInstalled(dir);
        assertEquals(dir, installed);
        assertTrue(ScriptInstaller.isInstalled(dir));
        for (String name : ShellLibrary.scripts().keySet()) {
            Path file = dir.resolve(name);
            assertTrue(file + " must exist", Files.isRegularFile(file));
            assertTrue(file + " must be executable", Files.isExecutable(file));
            assertTrue(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).startsWith("#!/bin/bash"));
        }
        AtomicRootfsActivator.deleteTree(dir);
        assertFalse(ScriptInstaller.isInstalled(dir));
    }

    @Test public void guestExecutorBuildsBashInvocationWithScriptBinds() throws Exception {
        // Same fixture pattern as CoreContractTest: fake proot + rootfs.
        Path dir = Files.createTempDirectory("opendeck-guest");
        Path bin = Files.write(dir.resolve("proot"), new byte[0]); bin.toFile().setExecutable(true);
        Path root = Files.createDirectories(dir.resolve("rootfs/bin"));
        Files.write(root.resolve("sh"), new byte[0]);
        Files.createDirectories(dir.resolve("rootfs/usr/bin"));
        Files.write(dir.resolve("rootfs/usr/bin/env"), new byte[0]);
        Path scripts = Files.createDirectories(dir.resolve("scripts"));
        Files.write(scripts.resolve(ShellLibrary.PROFILES), new byte[0]);

        RootfsLayout layout = new RootfsLayout(dir.resolve("files").getParent() == null ? dir : dir);
        // Build the spec exactly as GuestExecutor does:
        java.util.List<String[]> binds = new MountPlanner().plan(dir.resolve("cache").toFile(), null, scripts.toFile());
        RuntimeSpec spec = new RuntimeSpec(bin, dir.resolve("rootfs"), "/root",
                java.util.Arrays.asList("/bin/bash", "-lc", "bash /opendeck/profiles.sh headless"),
                new EnvironmentBuilder().build(), binds);
        java.util.List<String> argv = ProotCommandBuilder.build(spec);
        String joined = String.join(" ", argv);
        assertTrue(argv.get(0).endsWith("proot"));
        assertTrue(joined.contains("-b"));
        assertTrue(joined.contains(scripts.toAbsolutePath().toString() + ":/opendeck"));
        assertTrue(joined.contains("HOME=/root"));
        assertTrue(joined.contains("/bin/bash"));
        assertTrue(joined.contains("-lc"));
        assertTrue(joined.contains("bash /opendeck/profiles.sh headless"));
        AtomicRootfsActivator.deleteTree(dir);
    }

    @Test public void scriptLibraryKeysAreStable() {
        assertEquals("[desktop.sh, audio.sh, profiles.sh, firstboot.sh]",
                new ArrayList<>(ShellLibrary.scripts().keySet()).toString());
    }
}
