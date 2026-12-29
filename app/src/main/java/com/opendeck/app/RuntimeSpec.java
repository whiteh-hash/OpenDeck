package com.opendeck.app;
import java.nio.file.Path;import java.util.*;
public final class RuntimeSpec {
 public final Path proot,rootfs; public final String cwd; public final List<String> command; public final Map<String,String> environment; public final List<String[]> binds;
 public RuntimeSpec(Path p,Path r,String w,List<String> c,Map<String,String> e,List<String[]> b){
  proot=Objects.requireNonNull(p);rootfs=Objects.requireNonNull(r);cwd=w==null?"/root":w;
  command=Collections.unmodifiableList(new ArrayList<>(c));environment=Collections.unmodifiableMap(new HashMap<>(e));binds=Collections.unmodifiableList(new ArrayList<>(b));
  if(command.isEmpty())throw new IllegalArgumentException("Guest command is empty");
 }
}