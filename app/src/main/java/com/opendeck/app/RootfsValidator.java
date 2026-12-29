package com.opendeck.app;
import java.io.*;import java.nio.file.*;
public final class RootfsValidator {
 public void validate(Path root)throws IOException{
  Path r=root.toRealPath();Path sh=r.resolve("bin/sh");if(!Files.isExecutable(sh))throw new IOException("rootfs is missing executable /bin/sh");
  Path env=Files.exists(r.resolve("usr/bin/env"))?r.resolve("usr/bin/env"):r.resolve("bin/env");if(!Files.isRegularFile(env))throw new IOException("rootfs is missing env");
  Path dpkg=r.resolve("usr/bin/dpkg");if(!Files.isRegularFile(dpkg))throw new IOException("rootfs is missing dpkg");
  Path elf=sh.toRealPath();try(InputStream in=Files.newInputStream(elf)){byte[] h=in.readNBytes(20);if(h.length<20||h[0]!=0x7f||h[1]!='E'||h[2]!='L'||h[3]!='F')throw new IOException("/bin/sh is not ELF");int machine=(h[18]&255)|((h[19]&255)<<8);if(machine!=183)throw new IOException("rootfs executable is not AArch64 (e_machine="+machine+")");}
 }
}