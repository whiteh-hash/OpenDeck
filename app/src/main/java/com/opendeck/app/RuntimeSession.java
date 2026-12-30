package com.opendeck.app;
/** A live Linux session: child pid plus its interactive terminal (when started with one). */
public final class RuntimeSession{
 public final long pid;public final PtyBridge terminal;public volatile RuntimeState state=RuntimeState.RUNNING;public volatile Integer exitCode;public volatile Throwable failure;
 RuntimeSession(long p){pid=p;terminal=null;}
 RuntimeSession(PtyBridge t){pid=t.pid;terminal=t;}
}
