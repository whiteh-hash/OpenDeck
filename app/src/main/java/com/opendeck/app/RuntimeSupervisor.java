package com.opendeck.app;
import java.nio.file.*;import java.util.*;
public final class RuntimeSupervisor {
 private final SessionController sessions=new SessionController(new ProotBackend());
 /** Starts an interactive login shell in the rootfs, with host binds and PRoot host environment. */
 public RuntimeSession start(Path proot,Path rootfs,List<String[]>binds,Map<String,String>hostEnvironment)throws RuntimeFailure{
  if(Architecture.detect()!=Architecture.ARM64)throw new RuntimeFailure("This build requires ARM64");
  RuntimeSpec spec=new RuntimeSpec(proot,rootfs,"/root",Arrays.asList("/bin/bash","--login"),new EnvironmentBuilder().build(),binds==null?Collections.emptyList():binds);
  if(hostEnvironment!=null&&!hostEnvironment.isEmpty())spec.withHostEnvironment(hostEnvironment);
  return sessions.start(spec);
 }
 /** Compatibility entry point without binds or host environment. */
 public RuntimeSession start(Path proot,Path rootfs)throws RuntimeFailure{return start(proot,rootfs,Collections.emptyList(),Collections.<String,String>emptyMap());}
 public void stop()throws RuntimeFailure{sessions.stop();}public RuntimeSession current(){return sessions.current();}public void close(){sessions.close();}
}
