package com.opendeck.app;
import java.util.*;
public final class NativeRuntime {
 private static final boolean LOADED;static{boolean ok=false;try{System.loadLibrary("opendeck_runtime");ok=true;}catch(UnsatisfiedLinkError ignored){}LOADED=ok;}
 private NativeRuntime(){}
 public static boolean isLoaded(){return LOADED;}private static void check(){if(!LOADED)throw new IllegalStateException("Native OpenDeck runtime library is unavailable");}
 public static long spawn(List<String>a)throws RuntimeFailure{check();try{return nativeSpawn(a.toArray(new String[0]));}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 /** Spawns with the current environment extended by the given overrides. */
 public static long spawn(List<String>a,Map<String,String>environment)throws RuntimeFailure{check();try{return nativeSpawnWithEnvironment(a.toArray(new String[0]),flatten(environment));}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 /** Spawns attached to a pseudo-terminal; returns pid and master fd via {@link PtyBridge}. */
 public static PtyBridge spawnPty(List<String>a,Map<String,String>environment)throws RuntimeFailure{
  check();int[]master=new int[1];
  long pid;try{pid=nativeSpawnPty(a.toArray(new String[0]),flatten(environment),master);}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}
  return new PtyBridge(pid,master[0]);
 }
 public static int waitFor(long p)throws RuntimeFailure{check();try{return nativeWait(p);}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 public static void signal(long p,int s)throws RuntimeFailure{check();try{nativeSignal(p,s);}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 public static boolean hasPtySupport(){return LOADED&&nativeHasPtySupport();}
 static int ptyRead(int fd,byte[]buffer)throws RuntimeFailure{try{return nativePtyRead(fd,buffer);}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 static int ptyWrite(int fd,byte[]data,int length)throws RuntimeFailure{try{return nativePtyWrite(fd,data,length);}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 static void ptyClose(int fd){try{nativePtyClose(fd);}catch(RuntimeException ignored){}}
 private static String[] flatten(Map<String,String>environment){
  if(environment==null||environment.isEmpty())return new String[0];
  String[]flat=new String[environment.size()*2];int i=0;
  for(Map.Entry<String,String>e:environment.entrySet()){flat[i++]=e.getKey();flat[i++]=e.getValue();}
  return flat;
 }
 private static native long nativeSpawn(String[] argv);
 private static native long nativeSpawnWithEnvironment(String[] argv,String[] environment);
 private static native long nativeSpawnPty(String[] argv,String[] environment,int[] masterOut);
 private static native int nativePtyRead(int fd,byte[] buffer);
 private static native int nativePtyWrite(int fd,byte[] buffer,int length);
 private static native void nativePtyClose(int fd);
 private static native int nativeWait(long pid);private static native void nativeSignal(long pid,int signal);private static native boolean nativeHasPtySupport();
}
