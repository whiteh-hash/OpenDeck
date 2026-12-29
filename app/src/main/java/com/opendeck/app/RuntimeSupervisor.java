package com.opendeck.app;
import java.nio.file.*;import java.util.*;
public final class RuntimeSupervisor {
 private final SessionController sessions=new SessionController(new ProotBackend());
 public RuntimeSession start(Path proot,Path rootfs)throws RuntimeFailure{
  if(Architecture.detect()!=Architecture.ARM64)throw new RuntimeFailure("This build requires ARM64");
  RuntimeSpec spec=new RuntimeSpec(proot,rootfs,"/root",Arrays.asList("/bin/bash","--login"),new EnvironmentBuilder().build(),Collections.emptyList());
  return sessions.start(spec);
 }
 public void stop()throws RuntimeFailure{sessions.stop();}public RuntimeSession current(){return sessions.current();}public void close(){sessions.close();}
}