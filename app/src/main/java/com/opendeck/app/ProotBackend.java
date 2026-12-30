package com.opendeck.app;
public final class ProotBackend implements RuntimeBackend {
 public long start(RuntimeSpec s)throws RuntimeFailure{try{return NativeRuntime.spawn(ProotCommandBuilder.build(s),s.hostEnvironment());}catch(Exception e){throw new RuntimeFailure("Unable to start PRoot session",e);}}
 public PtyBridge startPty(RuntimeSpec s)throws RuntimeFailure{try{return NativeRuntime.spawnPty(ProotCommandBuilder.build(s),s.hostEnvironment());}catch(Exception e){throw new RuntimeFailure("Unable to start PRoot session",e);}}
 public int waitFor(long p)throws RuntimeFailure{try{return NativeRuntime.waitFor(p);}catch(Exception e){throw new RuntimeFailure("Unable to wait for Linux session",e);}}
 public void signal(long p,int sig)throws RuntimeFailure{try{NativeRuntime.signal(p,sig);}catch(Exception e){throw new RuntimeFailure("Unable to signal Linux session",e);}}
}
