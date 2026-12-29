package com.opendeck.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.util.concurrent.atomic.AtomicReference;

public final class InstallService extends Service {
 public static final String ACTION_INSTALL="com.opendeck.app.INSTALL_ISO", ACTION_CANCEL="com.opendeck.app.CANCEL_INSTALL", ACTION_PROGRESS="com.opendeck.app.INSTALL_PROGRESS";
 public static final String EXTRA_URI="iso_uri", EXTRA_SHA="iso_sha256", EXTRA_STATE="state", EXTRA_DETAIL="detail", EXTRA_DONE="done", EXTRA_TOTAL="total";
 private static final int NOTIFICATION_ID=42;
 private volatile Thread worker;
 private final AtomicReference<InstallProgress> latest=new AtomicReference<>();
 @Override public int onStartCommand(Intent intent,int flags,int startId){
  if(intent!=null&&ACTION_CANCEL.equals(intent.getAction())){Thread t=worker;if(t!=null)t.interrupt();return START_NOT_STICKY;}
  if(intent==null||!ACTION_INSTALL.equals(intent.getAction())){stopSelf(startId);return START_NOT_STICKY;}
  startForeground(NOTIFICATION_ID,notification("Preparing ISO installation",0,0,true));
  if(worker!=null&&worker.isAlive())return START_NOT_STICKY;
  Uri uri=Uri.parse(intent.getStringExtra(EXTRA_URI));String sha=intent.getStringExtra(EXTRA_SHA);
  worker=new Thread(()->runInstall(uri,sha,startId),"OpenDeck-ISO-install");worker.start();
  return START_NOT_STICKY;
 }
 private void runInstall(Uri uri,String sha,int startId){
  try{
   RootfsLayout layout=new RootfsLayout(getFilesDir().toPath());
   InstallResult result;
   try(ParcelFileDescriptor pfd=getContentResolver().openFileDescriptor(uri,"r")){
    if(pfd==null)throw new IOException("Android could not open the selected ISO descriptor");
    try(ParcelFileDescriptor.AutoCloseInputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(pfd)){
     FileChannel channel=stream.getChannel();
     result=new InstallCoordinator(layout).installSelectedIso(ByteSource.of(channel),sha,this::publish);
    }
   }
   publish(new InstallProgress(InstallState.READY,1,1,"Kali rootfs installed at "+result.rootfs));
  }catch(Exception e){
   String message=e instanceof InterruptedIOException?"Installation cancelled":(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());
   InstallState state=Thread.currentThread().isInterrupted()?InstallState.CANCELLED:InstallState.FAILED;
   publish(new InstallProgress(state,0,0,message));
  }finally{worker=null;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(startId);}
 }
 private void publish(InstallProgress p){
  latest.set(p);
  Intent update=new Intent(ACTION_PROGRESS).setPackage(getPackageName()).putExtra(EXTRA_STATE,p.state.name()).putExtra(EXTRA_DETAIL,p.detail).putExtra(EXTRA_DONE,p.completed).putExtra(EXTRA_TOTAL,p.total);
  sendBroadcast(update);
  boolean ongoing=p.state!=InstallState.READY&&p.state!=InstallState.FAILED&&p.state!=InstallState.CANCELLED;
  NotificationManager manager=getSystemService(NotificationManager.class);
  manager.notify(NOTIFICATION_ID,notification(p.detail,p.completed,p.total,ongoing));
 }
 private Notification notification(String text,long done,long total,boolean ongoing){
  String channel="opendeck_install";
  NotificationManager manager=getSystemService(NotificationManager.class);
  if(Build.VERSION.SDK_INT>=26&&manager.getNotificationChannel(channel)==null)manager.createNotificationChannel(new NotificationChannel(channel,"OpenDeck installation",NotificationManager.IMPORTANCE_LOW));
  Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,channel):new Notification.Builder(this);
  Intent cancel=new Intent(this,InstallService.class).setAction(ACTION_CANCEL);
  PendingIntent pi=PendingIntent.getService(this,43,cancel,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
  b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("OpenDeck · Kali ARM64").setContentText(text).setOngoing(ongoing);
  if(total>0)b.setProgress(100,(int)Math.min(100,done*100/total),false);else b.setProgress(0,0,true);
  if(ongoing)b.addAction(new Notification.Action.Builder(null,"Cancel",pi).build());
  return b.build();
 }
 @Override public void onDestroy(){Thread t=worker;if(t!=null)t.interrupt();super.onDestroy();}
 @Override public android.os.IBinder onBind(Intent intent){return null;}
}
