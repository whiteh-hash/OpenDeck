package com.opendeck.app;
public final class InstallProgress {
 public final InstallState state; public final long completed,total; public final String detail;
 public InstallProgress(InstallState s,long c,long t,String d){state=s;completed=Math.max(0,c);total=Math.max(0,t);detail=d==null?"":d;}
 public boolean isDeterminate(){return total>0;}
 public int percent(){return total<=0? -1:(int)Math.min(100,(completed*100L)/total);}
}