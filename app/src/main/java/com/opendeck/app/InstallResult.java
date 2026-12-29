package com.opendeck.app;
import java.nio.file.Path;
public final class InstallResult {
 public final Path rootfs; public final String sha256;
 public InstallResult(Path p,String h){rootfs=p;sha256=h;}
}