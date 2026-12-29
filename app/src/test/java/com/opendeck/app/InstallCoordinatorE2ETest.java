package com.opendeck.app;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.security.MessageDigest;
import org.apache.commons.compress.archivers.tar.*;
import org.tukaani.xz.*;

public class InstallCoordinatorE2ETest {
 private static byte[] fakeArm64Elf(){
  byte[] b=new byte[64];b[0]=0x7f;b[1]='E';b[2]='L';b[3]='F';b[4]=2;b[5]=1;b[6]=1;b[18]=(byte)183;b[19]=0;return b;
 }
 private static byte[] makeRootfsArchive()throws Exception{
  ByteArrayOutputStream bytes=new ByteArrayOutputStream();
  try(XZOutputStream xz=new XZOutputStream(bytes,new LZMA2Options());TarArchiveOutputStream tar=new TarArchiveOutputStream(xz)){
   byte[] elf=fakeArm64Elf();
   for(String name:new String[]{"bin/sh","usr/bin/env","usr/bin/dpkg"}){
    TarArchiveEntry e=new TarArchiveEntry(name);e.setSize(elf.length);e.setMode(0755);tar.putArchiveEntry(e);tar.write(elf);tar.closeArchiveEntry();
   }
   tar.finish();
  }
  return bytes.toByteArray();
 }
 private static String sha256(byte[] data)throws Exception{
  byte[] digest=MessageDigest.getInstance("SHA-256").digest(data);StringBuilder out=new StringBuilder();
  for(byte b:digest)out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return out.toString();
 }
 @Test public void completeInstallDownloadsVerifiesExtractsValidatesAndActivates()throws Exception{
  byte[] archive=makeRootfsArchive();Path temp=Files.createTempDirectory("opendeck-e2e");
  RootfsLayout layout=new RootfsLayout(temp);
  ArtifactSource localSource=(manifest,destination,observer)->{
   Files.createDirectories(destination.getParent());Files.copy(writeArchive(temp,archive),destination,StandardCopyOption.REPLACE_EXISTING);
   if(observer!=null)observer.onProgress(archive.length,archive.length);return destination;
  };
  RootfsManifest manifest=new RootfsManifest(URI.create("https://unit.test/kali-rootfs.tar.xz"),sha256(archive),archive.length);
  InstallCoordinator coordinator=new InstallCoordinator(layout,localSource,Architecture.ARM64);
  java.util.List<InstallProgress> events=new java.util.ArrayList<>();
  InstallResult result=coordinator.install(new InstallPlan(manifest),events::add);
  assertTrue(Files.isRegularFile(result.rootfs.resolve("bin/sh")));
  assertTrue(Files.isRegularFile(result.rootfs.resolve("usr/bin/dpkg")));
  assertEquals(InstallState.READY,new InstallJournal(layout.journal).read());
  assertTrue(events.stream().anyMatch(e->e.state==InstallState.VERIFYING));
  assertTrue(events.stream().anyMatch(e->e.state==InstallState.EXTRACTING));
  assertTrue(events.stream().anyMatch(e->e.state==InstallState.ACTIVATING));
  AtomicRootfsActivator.deleteTree(temp);
 }
 private static Path writeArchive(Path dir,byte[] data)throws IOException{Path p=dir.resolve("fixture.tar.xz");Files.write(p,data);return p;}
}
