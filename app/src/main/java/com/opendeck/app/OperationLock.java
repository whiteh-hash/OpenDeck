package com.opendeck.app;
import java.io.*;import java.nio.channels.*;import java.nio.file.*;
public final class OperationLock implements AutoCloseable {
 private final FileChannel channel;private final FileLock lock;
 private OperationLock(FileChannel c,FileLock l){channel=c;lock=l;}
 public static OperationLock acquire(Path p)throws IOException{Files.createDirectories(p.toAbsolutePath().getParent());FileChannel c=FileChannel.open(p,StandardOpenOption.CREATE,StandardOpenOption.WRITE);try{FileLock l=c.tryLock();if(l==null)throw new IOException("Another OpenDeck operation is active");return new OperationLock(c,l);}catch(IOException|RuntimeException t){c.close();throw t;}}
 public void close()throws IOException{try{lock.release();}finally{channel.close();}}
}