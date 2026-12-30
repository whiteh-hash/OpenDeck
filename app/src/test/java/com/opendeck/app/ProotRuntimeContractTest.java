package com.opendeck.app;

import org.junit.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/** Contract tests for the pinned PRoot runtime wiring (no network needed). */
public class ProotRuntimeContractTest {
 @Test public void installerDetectsMissingRuntime() throws Exception {
  Path dir=Files.createTempDirectory("opendeck-proot-missing");
  assertFalse(ProotInstaller.isInstalled(dir));
  AtomicRootfsActivator.deleteTree(dir);
 }
 @Test public void hostEnvironmentPointsAtLoaderAndLibraries(){
  Path nativeDir=Paths.get("/data/user/0/com.opendeck.app/files/kali/native");
  Path cache=Paths.get("/cache");
  Map<String,String> env=ProotInstaller.hostEnvironment(nativeDir,cache);
  assertEquals(nativeDir.resolve("lib").toString(),env.get("LD_LIBRARY_PATH"));
  assertEquals(nativeDir.resolve("libexec/loader").toString(),env.get("PROOT_LOADER"));
  assertEquals("1",env.get("PROOT_NO_SECCOMP"));
  assertEquals(cache.toString(),env.get("PROOT_TMP_DIR"));
 }
 @Test public void artifactsAreHttpsAndSha256Pinned(){
  for(String[] pin:new String[][]{
   {ProotArtifacts.PROOT_URL,ProotArtifacts.PROOT_SHA256},
   {ProotArtifacts.LIBTALLOC_URL,ProotArtifacts.LIBTALLOC_SHA256},
   {ProotArtifacts.LIBANDROID_SHMEM_URL,ProotArtifacts.LIBANDROID_SHMEM_SHA256}}){
   assertTrue("artifact must come from the official repo over HTTPS: "+pin[0],
    pin[0].startsWith(ProotArtifacts.REPO));
   assertTrue("artifact digest must be a pinned SHA-256",pin[1].matches("[0-9a-f]{64}"));
  }
 }
 @Test public void specCarriesHostEnvironmentSeparatelyFromGuest(){
  RuntimeSpec spec=new RuntimeSpec(Paths.get("/bin/proot"),Paths.get("/rootfs"),"/root",
   List.of("/bin/bash","--login"),Map.of("HOME","/root"),List.<String[]>of());
  assertTrue(spec.hostEnvironment().isEmpty());
  spec.withHostEnvironment(Map.of("PROOT_LOADER","/loader"));
  assertEquals("/loader",spec.hostEnvironment().get("PROOT_LOADER"));
  try{spec.hostEnvironment().put("PROOT_LOADER","/other");fail("host environment must be immutable");}
  catch(UnsupportedOperationException expected){}
 }
 @Test public void ptySessionWrapsPidAndMaster(){
  PtyBridge bridge=new PtyBridge(4242,7);
  assertEquals(4242,bridge.pid);
  assertFalse(bridge.isClosed());
  bridge.close();
  assertTrue(bridge.isClosed());
 }
 @Test public void runtimeSupervisorSpecIsInteractiveLoginShell() throws Exception {
  Path dir=Files.createTempDirectory("opendeck-proot-argv");
  Path bin=Files.write(dir.resolve("proot"),new byte[0]);bin.toFile().setExecutable(true);
  Path root=Files.createDirectories(dir.resolve("rootfs/bin"));
  Files.write(root.resolve("sh"),new byte[0]);
  Files.createDirectories(dir.resolve("rootfs/usr/bin"));
  Files.write(dir.resolve("rootfs/usr/bin/env"),new byte[0]);
  RuntimeSpec spec=new RuntimeSpec(bin,dir.resolve("rootfs"),"/root",
   Arrays.asList("/bin/bash","--login"),new EnvironmentBuilder().build(),Collections.emptyList());
  List<String>argv=ProotCommandBuilder.build(spec);
  assertEquals("/bin/bash",argv.get(argv.size()-2));
  assertEquals("--login",argv.get(argv.size()-1));
  assertTrue(argv.contains("/usr/bin/env"));
  assertTrue(argv.contains("HOME=/root"));
  AtomicRootfsActivator.deleteTree(dir);
 }
}
