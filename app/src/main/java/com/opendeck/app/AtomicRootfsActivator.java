package com.opendeck.app;
import java.io.IOException;import java.nio.file.*;
public final class AtomicRootfsActivator {
 public void activate(Path staging,Path current,Path backup)throws IOException{
  if(!Files.isDirectory(staging))throw new IOException("Staging rootfs does not exist");
  deleteTree(backup);boolean movedOld=false;
  try{if(Files.exists(current)){move(current,backup);movedOld=true;}move(staging,current);}
  catch(IOException failure){if(movedOld&&!Files.exists(current))try{move(backup,current);}catch(IOException rollback){failure.addSuppressed(rollback);}throw failure;}
 }
 private static void move(Path a,Path b)throws IOException{try{Files.move(a,b,StandardCopyOption.ATOMIC_MOVE);}catch(AtomicMoveNotSupportedException e){Files.move(a,b);}}
 public static void deleteTree(Path p)throws IOException{if(!Files.exists(p))return;try(java.util.stream.Stream<Path>s=Files.walk(p)){for(Path x:(Iterable<Path>)s.sorted(java.util.Comparator.reverseOrder())::iterator)Files.deleteIfExists(x);}}
}