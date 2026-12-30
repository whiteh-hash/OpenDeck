package com.opendeck.app;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
/** A live pseudo-terminal master bound to a spawned Linux session. */
public final class PtyBridge {
 /** Returns whether interactive terminal transport is available in this build. */
 public static boolean isAvailable(){return NativeRuntime.hasPtySupport();}
 public static void requireAvailable(){if(!isAvailable())throw new UnsupportedOperationException("PTY transport is not implemented in this runtime build; interactive terminal is disabled");}
 public final long pid;private final int master;private volatile boolean closed;
 PtyBridge(long pid,int master){this.pid=pid;this.master=master;}
 /** Reads up to {@code buffer.length} bytes; 0 means end of stream. */
 public int read(byte[] buffer)throws IOException{
  if(closed)return 0;
  try{return NativeRuntime.ptyRead(master,buffer);}
  catch(RuntimeFailure e){throw new IOException("Terminal read failed",e);}
 }
 /** Reads one chunk and decodes it as UTF-8 text; null at end of stream. */
 public String readText(int chunkSize)throws IOException{
  byte[]buffer=new byte[Math.max(64,chunkSize)];int n=read(buffer);
  return n<=0?null:new String(buffer,0,n,StandardCharsets.UTF_8);
 }
 public void write(String text)throws IOException{
  if(text==null||text.isEmpty())return;
  write(text.getBytes(StandardCharsets.UTF_8));
 }
 public void write(byte[]data)throws IOException{
  if(closed||data.length==0)return;
  try{NativeRuntime.ptyWrite(master,data,data.length);}
  catch(RuntimeFailure e){throw new IOException("Terminal write failed",e);}
 }
 public boolean isClosed(){return closed;}
 public synchronized void close(){
  if(closed)return;closed=true;
  try{NativeRuntime.ptyClose(master);}
  catch(Throwable ignored){/* native library unavailable: fd dies with the process */}
 }
}
