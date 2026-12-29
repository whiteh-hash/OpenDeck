package com.opendeck.app;

import org.junit.Test;
import java.net.URI;
import java.nio.file.*;
import static org.junit.Assert.*;

public class CoreContractTest {
 @Test public void progressIsIndeterminateWithoutLength(){assertEquals(-1,new InstallProgress(InstallState.DOWNLOADING,4,0,"").percent());}
 @Test public void progressNeverExceedsOneHundred(){assertEquals(100,new InstallProgress(InstallState.DOWNLOADING,120,100,"").percent());}
 @Test public void manifestRequiresHttpsAndSha256(){
  new RootfsManifest(URI.create("https://example.invalid/rootfs.tar.xz"),new String(new char[64]).replace('\0','a'),0);
  try{new RootfsManifest(URI.create("http://example.invalid/rootfs.tar.xz"),new String(new char[64]).replace('\\0','a'),0);fail("http must be rejected");}catch(IllegalArgumentException expected){}
  try{new RootfsManifest(URI.create("https://example.invalid/rootfs.tar.xz"),"bad",0);fail("invalid digest must be rejected");}catch(IllegalArgumentException expected){}
 }
 @Test public void journalRoundTripsState()throws Exception{
  Path dir=Files.createTempDirectory("opendeck-journal");InstallJournal j=new InstallJournal(dir.resolve("state.properties"));
  j.write(InstallState.VALIDATING,"test");assertEquals(InstallState.VALIDATING,j.read());AtomicRootfsActivator.deleteTree(dir);
 }
 @Test public void sha256MatchesKnownContent()throws Exception{
  Path f=Files.createTempFile("opendeck-sha",".txt");Files.write(f,"abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
  assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",new Sha256Verifier().digest(f));Files.delete(f);
 }
 @Test public void prootBuilderRejectsTraversal()throws Exception{
  Path dir=Files.createTempDirectory("opendeck-proot");Path bin=Files.write(dir.resolve("proot"),new byte[0]);bin.toFile().setExecutable(true);
  Path root=Files.createDirectories(dir.resolve("rootfs/bin"));Files.write(root.resolve("sh"),new byte[0]);
  RuntimeSpec spec=new RuntimeSpec(bin,dir.resolve("rootfs"),"/root/../escape",java.util.List.of("/bin/sh"),java.util.Map.of(),java.util.List.of());
  try{ProotCommandBuilder.build(spec);fail("traversal must be rejected");}catch(IllegalArgumentException expected){}
  AtomicRootfsActivator.deleteTree(dir);
 }
}
