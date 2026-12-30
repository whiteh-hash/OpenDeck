package com.opendeck.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs a one-shot command inside the installed Kali rootfs through PRoot and
 * captures its output until the session ends. Independent of the interactive
 * terminal session (a separate PRoot process on the same rootfs is fine for
 * package operations and script launches).
 */
public final class GuestExecutor {
    public static final class Result {
        public final int exitCode; public final String output;
        Result(int exitCode, String output) { this.exitCode = exitCode; this.output = output; }
        public boolean ok() { return exitCode == 0; }
    }

    /** Default watchdog: apt installs of full profiles can take a long while. */
    private static final long DEFAULT_TIMEOUT_MILLIS = 30L * 60 * 1000;
    private static final AtomicLong EXECUTIONS = new AtomicLong();

    public interface OutputObserver { void onLine(String line); }

    public static Result execute(Path filesDir, String guestCommand) throws IOException {
        return execute(filesDir, guestCommand, DEFAULT_TIMEOUT_MILLIS, null);
    }

    public static Result execute(Path filesDir, String guestCommand, long timeoutMillis, OutputObserver observer)
            throws IOException {
        RootfsLayout layout = new RootfsLayout(filesDir);
        return executeLayout(layout, guestCommand, timeoutMillis, observer);
    }

    public static Result executeLayout(RootfsLayout layout, String guestCommand, long timeoutMillis, OutputObserver observer)
            throws IOException {
        if (guestCommand == null || guestCommand.trim().isEmpty() || guestCommand.contains("\n") || guestCommand.contains("\0")) {
            throw new IOException("Invalid guest command");
        }
        Path proot = ProotInstaller.ensureInstalled(layout.nativeDir, null);
        ScriptInstaller.ensureInstalled(layout.scripts);
        // files/kali/../../cache == the app's cacheDir (sibling of filesDir).
        Path cache = layout.base.getParent().getParent().resolve("cache").normalize();
        List<String[]> binds = binds(layout);
        RuntimeSpec spec = new RuntimeSpec(proot, layout.current, "/root",
                java.util.Arrays.asList("/bin/bash", "-lc", guestCommand),
                new EnvironmentBuilder().build(), binds);
        Map<String, String> hostEnvironment = ProotInstaller.hostEnvironment(layout.nativeDir, cache);
        spec.withHostEnvironment(hostEnvironment);
        String name = "OpenDeck-guest-" + EXECUTIONS.incrementAndGet();
        PtyBridge terminal;
        try {
            terminal = NativeRuntime.spawnPty(ProotCommandBuilder.build(spec), hostEnvironment);
        } catch (Exception e) {
            throw new IOException("Unable to start guest command: " + safeMessage(e), e);
        }
        StringBuilder output = new StringBuilder();
        long deadline = System.currentTimeMillis() + Math.max(1000, timeoutMillis);
        java.util.concurrent.ScheduledExecutorService watchdog = null;
        if (timeoutMillis > 0) {
            watchdog = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
            watchdog.schedule(() -> { try { NativeRuntime.signal(terminal.pid, 9); } catch (Throwable ignored) {} },
                    timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        try {
            byte[] buffer = new byte[8192];
            while (true) {
                int n = terminal.read(buffer);
                if (n <= 0) break;
                String chunk = new String(buffer, 0, n, StandardCharsets.UTF_8);
                output.append(chunk);
                if (observer != null) {
                    for (String line : chunk.split("\n", -1)) if (!line.isEmpty()) observer.onLine(line);
                }
                if (System.currentTimeMillis() > deadline) break;
            }
            int code;
            try { code = NativeRuntime.waitFor(terminal.pid); }
            catch (RuntimeFailure e) { code = -1; output.append("\n[guest wait failed: ").append(safeMessage(e)).append(']'); }
            return new Result(code, output.toString());
        } finally {
            if (watchdog != null) watchdog.shutdownNow();
            terminal.close();
        }
    }

    /** Binds used by every guest execution: host cache, external storage and /opendeck scripts. */
    static List<String[]> binds(RootfsLayout layout) {
        return binds(layout, null);
    }

    static List<String[]> binds(RootfsLayout layout, java.io.File externalFiles) {
        java.io.File cacheDir = layout.base.getParent().getParent().resolve("cache").toFile();
        return new MountPlanner().plan(cacheDir, externalFiles, layout.scripts.toFile());
    }

    private static String safeMessage(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
