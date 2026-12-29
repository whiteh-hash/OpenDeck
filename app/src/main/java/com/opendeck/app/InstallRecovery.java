package com.opendeck.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Repairs an interrupted rootfs activation before the UI offers installation again. */
public final class InstallRecovery {
    private final RootfsValidator validator = new RootfsValidator();

    public InstallState recover(RootfsLayout layout) throws IOException {
        InstallJournal journal = new InstallJournal(layout.journal);
        InstallState state = journal.read();
        if (state == InstallState.READY || state == InstallState.IDLE ||
                state == InstallState.FAILED || state == InstallState.CANCELLED) return state;
        OperationLock lock;
        try { lock = OperationLock.acquire(layout.base.resolve("install.lock")); }
        catch (java.nio.channels.OverlappingFileLockException e) { return state; }
        catch (IOException e) {
            if (e.getMessage() != null && e.getMessage().contains("Another OpenDeck operation is active")) return state;
            throw e;
        }
        try (OperationLock held = lock) {
        boolean currentValid = valid(layout.current);
        if (!currentValid && Files.exists(layout.backup)) {
            AtomicRootfsActivator.deleteTree(layout.current);
            try {
                Files.move(layout.backup, layout.current, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(layout.backup, layout.current);
            }
            currentValid = valid(layout.current);
        }
        AtomicRootfsActivator.deleteTree(layout.staging);
        if (currentValid) {
            journal.write(InstallState.READY, "recovered after interrupted activation");
            return InstallState.READY;
        }
        journal.write(InstallState.FAILED, "interrupted installation recovered; previous rootfs restored when available");
        return InstallState.FAILED;
        }
    }

    private boolean valid(Path path) {
        if (!Files.isDirectory(path)) return false;
        try { validator.validate(path); return true; }
        catch (IOException | RuntimeException ignored) { return false; }
    }
}
