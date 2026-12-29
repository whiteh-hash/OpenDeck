package com.opendeck.app;
import java.util.*;
public final class NativeRuntime {
 private static final boolean LOADED;static{boolean ok=false;try{System.loadLibrary("opendeck_runtime");ok=true;}catch(UnsatisfiedLinkError ignored){}LOADED=ok;}
 private NativeRuntime(){}
 public static boolean isLoaded(){return LOADED;}private static void check(){if(!LOADED)throw new IllegalStateException("Native OpenDeck runtime library is unavailable");}
 public static long spawn(List<String>a)throws RuntimeFailure{check();try{return nativeSpawn(a.toArray(new String[0]));}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 public static int waitFor(long p)throws RuntimeFailure{check();try{return nativeWait(p);}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 public static void signal(long p,int s)throws RuntimeFailure{check();try{nativeSignal(p,s);}catch(RuntimeException e){throw new RuntimeFailure(e.getMessage(),e);}}
 public static boolean hasPtySupport(){return LOADED&&nativeHasPtySupport();}
 private static native long nativeSpawn(String[] argv);private static native int nativeWait(long pid);private static native void nativeSignal(long pid,int signal);private static native boolean nativeHasPtySupport();
}