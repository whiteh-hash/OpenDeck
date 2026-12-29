package com.opendeck.app;
import android.app.*;import android.content.Context;import android.os.Build;
public final class NotificationFactory {
 private static final String CHANNEL="opendeck_runtime";
 public static Notification create(Context c,String text){
  if(Build.VERSION.SDK_INT>=26){NotificationManager m=c.getSystemService(NotificationManager.class);if(m.getNotificationChannel(CHANNEL)==null)m.createNotificationChannel(new NotificationChannel(CHANNEL,"OpenDeck runtime",NotificationManager.IMPORTANCE_LOW));}
  Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(c,CHANNEL):new Notification.Builder(c);
  return b.setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("OpenDeck").setContentText(text).setOngoing(true).build();
 }
}