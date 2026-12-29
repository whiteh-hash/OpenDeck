package com.opendeck.app;
import java.util.concurrent.*;
public final class SessionController {
 private final RuntimeBackend backend;private final ExecutorService waiter=Executors.newSingleThreadExecutor();private volatile RuntimeSession active;
 public SessionController(RuntimeBackend b){backend=b;}
 public synchronized RuntimeSession start(RuntimeSpec spec)throws RuntimeFailure{if(active!=null&&active.state==RuntimeState.RUNNING)throw new RuntimeFailure("A Linux session is already running");long pid=backend.start(spec);RuntimeSession s=new RuntimeSession(pid);active=s;waiter.submit(()->{try{s.exitCode=backend.waitFor(pid);s.state=RuntimeState.STOPPED;}catch(RuntimeFailure e){s.failure=e;s.state=RuntimeState.FAILED;}});return s;}
 public synchronized void stop()throws RuntimeFailure{if(active!=null&&active.state==RuntimeState.RUNNING){active.state=RuntimeState.STOPPING;backend.signal(active.pid,15);}}
 public RuntimeSession current(){return active;}
 public void close(){waiter.shutdown();}
}