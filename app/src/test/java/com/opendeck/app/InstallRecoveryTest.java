package com.opendeck.app;

import org.junit.Test;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import static org.junit.Assert.*;

public class InstallRecoveryTest {
    private static void makeValidRootfs(Path root) throws Exception {
        Path sh=root.resolve("bin/sh");Files.createDirectories(sh.getParent());
        byte[] elf=new byte[64];elf[0]=0x7f;elf[1]='E';elf[2]='L';elf[3]='F';elf[4]=2;elf[5]=1;elf[6]=1;elf[18]=(byte)183;
        Files.write(sh,elf);
        Files.setPosixFilePermissions(sh,EnumSet.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
        Path env=root.resolve("usr/bin/env");Files.createDirectories(env.getParent());Files.write(env,new byte[]{1});
        Path dpkg=root.resolve("usr/bin/dpkg");Files.write(dpkg,new byte[]{1});
    }
    @Test public void interruptedActivationRestoresPreviousRootfsAndClearsStaging() throws Exception {
        Path base=Files.createTempDirectory("opendeck-recovery");
        try {
            RootfsLayout layout=new RootfsLayout(base);layout.create();
            Files.createDirectories(layout.backup);makeValidRootfs(layout.backup);
            Files.createDirectories(layout.staging);Files.write(layout.staging.resolve("partial"),new byte[]{1});
            new InstallJournal(layout.journal).write(InstallState.ACTIVATING,"atomic switch");
            assertEquals(InstallState.READY,new InstallRecovery().recover(layout));
            assertTrue(Files.isExecutable(layout.current.resolve("bin/sh")));
            assertFalse(Files.exists(layout.staging));
            assertEquals(InstallState.READY,new InstallJournal(layout.journal).read());
        } finally { AtomicRootfsActivator.deleteTree(base); }
    }
    @Test public void interruptedExtractionWithoutBackupIsMarkedFailed() throws Exception {
        Path base=Files.createTempDirectory("opendeck-recovery-empty");
        try {
            RootfsLayout layout=new RootfsLayout(base);layout.create();
            Files.createDirectories(layout.staging);Files.write(layout.staging.resolve("partial"),new byte[]{1});
            new InstallJournal(layout.journal).write(InstallState.EXTRACTING,"extracting");
            assertEquals(InstallState.FAILED,new InstallRecovery().recover(layout));
            assertFalse(Files.exists(layout.staging));
        } finally { AtomicRootfsActivator.deleteTree(base); }
    }
}
