package com.opendeck.app;
import java.util.concurrent.*;
public final class SessionController {
 private final RuntimeBackend backend;private final ExecutorService waiter=Executors.newSingleThreadExecutor();private volatile RuntimeSession active;
 public SessionController(RuntimeBackend b){backend=b;}
 public synchronized RuntimeSession start(RuntimeSpec spec)throws RuntimeFailure{
  if(active!=null&&active.state==RuntimeState.RUNNING)throw new RuntimeFailure("A Linux session is already running");
  PtyBridge terminal=backend.startPty(spec);
  RuntimeSession s=new RuntimeSession(terminal);active=s;
  waiter.submit(()->{try{s.exitCode=backend.waitFor(terminal.pid);s.state=RuntimeState.STOPPED;}
   catch(RuntimeFailure e){s.failure=e;s.state=RuntimeState.FAILED;}
   finally{terminal.close();}});
  return s;
 }
 public synchronized void stop()throws RuntimeFailure{
  if(active!=null&&active.state==RuntimeState.RUNNING){
   active.state=RuntimeState.STOPPING;
   try{backend.signal(active.pid,15);}catch(RuntimeFailure e){active.state=RuntimeState.FAILED;throw e;}
  }
 }
 public RuntimeSession current(){return active;}
 public void close(){waiter.shutdown();}
}
