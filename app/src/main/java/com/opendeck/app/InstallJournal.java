package com.opendeck.app;
import java.io.*;import java.nio.file.*;import java.util.Properties;
public final class InstallJournal {
 private final Path file;public InstallJournal(Path p){file=p;}
 public synchronized void write(InstallState state,String detail)throws IOException{Properties p=new Properties();p.setProperty("state",state.name());p.setProperty("detail",detail==null?"":detail);p.setProperty("updated",Long.toString(System.currentTimeMillis()));Path tmp=file.resolveSibling(file.getFileName()+".tmp");try(OutputStream o=Files.newOutputStream(tmp)){p.store(o,"OpenDeck install journal");}try{Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}catch(AtomicMoveNotSupportedException e){Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);}}
 public synchronized InstallState read()throws IOException{if(!Files.exists(file))return InstallState.IDLE;Properties p=new Properties();try(InputStream i=Files.newInputStream(file)){p.load(i);}try{return InstallState.valueOf(p.getProperty("state","IDLE"));}catch(IllegalArgumentException e){return InstallState.FAILED;}}
}