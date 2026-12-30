package com.opendeck.app;
import java.io.File;import java.util.*;
/** Plans the host->guest bind mounts exposed inside the Kali session. */
public final class MountPlanner {
 /** Binds: app cache → /tmp/opendeck-host, external files → /mnt/shared, guest scripts → /opendeck. */
 public List<String[]> plan(File appTmp,File shared){return plan(appTmp,shared,null);}
 public List<String[]> plan(File appTmp,File shared,File scripts){
  List<String[]>m=new ArrayList<>();
  if(appTmp!=null&&appTmp.isDirectory())m.add(new String[]{appTmp.getAbsolutePath(),"/tmp/opendeck-host"});
  if(shared!=null&&shared.isDirectory())m.add(new String[]{shared.getAbsolutePath(),"/mnt/shared"});
  if(scripts!=null&&scripts.isDirectory())m.add(new String[]{scripts.getAbsolutePath(),"/opendeck"});
  return Collections.unmodifiableList(m);
 }
}
