package com.opendeck.app;
public interface RuntimeBackend {
 long start(RuntimeSpec spec)throws RuntimeFailure;
 /** Starts the session attached to a pseudo-terminal for interactive use. */
 PtyBridge startPty(RuntimeSpec spec)throws RuntimeFailure;
 int waitFor(long pid)throws RuntimeFailure;
 void signal(long pid,int signal)throws RuntimeFailure;
}
