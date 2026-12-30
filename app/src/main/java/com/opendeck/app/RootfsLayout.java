package com.opendeck.app;
import java.nio.file.*;
public final class RootfsLayout {
 public final Path base,downloads,staging,current,backup,journal,nativeDir,scripts;
 public RootfsLayout(Path files){base=files.resolve("kali");downloads=base.resolve("downloads");staging=base.resolve("staging");current=base.resolve("rootfs");backup=base.resolve("rootfs.previous");journal=base.resolve("install.properties");nativeDir=base.resolve("native");scripts=base.resolve("scripts");}
 public void create()throws java.io.IOException{Files.createDirectories(downloads);Files.createDirectories(staging);}
}
