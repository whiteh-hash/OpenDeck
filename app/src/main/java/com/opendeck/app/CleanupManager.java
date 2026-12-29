package com.opendeck.app;
import java.io.IOException;import java.nio.file.*;
public final class CleanupManager {public void removeDownloadCache(RootfsLayout l)throws IOException{AtomicRootfsActivator.deleteTree(l.downloads);Files.createDirectories(l.downloads);}public void removeBackup(RootfsLayout l)throws IOException{AtomicRootfsActivator.deleteTree(l.backup);}}