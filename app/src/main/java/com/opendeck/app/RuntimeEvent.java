package com.opendeck.app;
public final class RuntimeEvent {
 public final String type,detail; public final long elapsedMillis;
 public RuntimeEvent(String t,String d,long e){type=t;detail=d;elapsedMillis=e;}
}