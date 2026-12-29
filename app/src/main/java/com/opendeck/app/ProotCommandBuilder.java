package com.opendeck.app;
import java.nio.file.*;import java.util.*;
public final class ProotCommandBuilder {
 public static List<String> build(RuntimeSpec s){
  Path proot=s.proot.toAbsolutePath().normalize(),root=s.rootfs.toAbsolutePath().normalize();
  if(!Files.isRegularFile(proot)||!Files.isExecutable(proot))throw new IllegalArgumentException("PRoot binary is missing or not executable");
  if(!Files.isDirectory(root)||!Files.isRegularFile(root.resolve("bin/sh")))throw new IllegalArgumentException("Kali rootfs is invalid");
  if(!s.cwd.startsWith("/")||s.cwd.contains(".."))throw new IllegalArgumentException("Invalid guest working directory");
  List<String>a=new ArrayList<>(Arrays.asList(proot.toString(),"-r",root.toString(),"-w",s.cwd));
  for(String[] b:s.binds){if(b.length!=2||!Files.exists(Paths.get(b[0]))||!b[1].startsWith("/")||b[1].contains("..")||b[0].contains(":"))throw new IllegalArgumentException("Invalid bind mount");a.add("-b");a.add(Paths.get(b[0]).toAbsolutePath().normalize()+":"+b[1]);}
  a.add("--");a.add("/usr/bin/env");a.add("-i");
  for(Map.Entry<String,String>e:s.environment.entrySet()){if(!e.getKey().matches("[A-Za-z_][A-Za-z0-9_]*")||e.getValue().contains("\n")||e.getValue().contains("\0"))throw new IllegalArgumentException("Invalid environment");a.add(e.getKey()+"="+e.getValue());}
  a.addAll(s.command);return Collections.unmodifiableList(a);
 }
}