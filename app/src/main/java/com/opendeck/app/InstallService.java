package com.opendeck.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;

public final class InstallService extends Service {
 public static final String ACTION_INSTALL="com.opendeck.app.INSTALL_ISO", ACTION_INSTALL_TORRENT="com.opendeck.app.INSTALL_KALI_TORRENT", ACTION_CANCEL="com.opendeck.app.CANCEL_INSTALL", ACTION_PROGRESS="com.opendeck.app.INSTALL_PROGRESS";
 public static final String EXTRA_URI="iso_uri", EXTRA_SHA="iso_sha256", EXTRA_STATE="state", EXTRA_DETAIL="detail", EXTRA_DONE="done", EXTRA_TOTAL="total", EXTRA_SPEED="speed", EXTRA_ISO_PATH="iso_path", EXTRA_PEERS="peers", EXTRA_SEEDS="seeds";
 private static final int NOTIFICATION_ID=42;
 private volatile Thread worker;
 private final AtomicReference<InstallProgress> latest=new AtomicReference<>();
 private android.os.PowerManager.WakeLock wakeLock;
 private android.net.wifi.WifiManager.WifiLock wifiLock;
 @Override public int onStartCommand(Intent intent,int flags,int startId){
  if(intent!=null&&ACTION_CANCEL.equals(intent.getAction())){Thread t=worker;if(t!=null)t.interrupt();return START_NOT_STICKY;}
  if(intent==null||(!ACTION_INSTALL.equals(intent.getAction())&&!ACTION_INSTALL_TORRENT.equals(intent.getAction()))){stopSelf(startId);return START_NOT_STICKY;}
  startForeground(NOTIFICATION_ID,notification("Preparing Kali installation",0,0,true,0));
  if(worker!=null&&worker.isAlive())return START_NOT_STICKY;
  boolean torrent=ACTION_INSTALL_TORRENT.equals(intent.getAction());
  Uri uri=torrent?null:Uri.parse(intent.getStringExtra(EXTRA_URI));
  String sha=intent.getStringExtra(EXTRA_SHA);
  acquireWakeLocks();
  worker=new Thread(()->{try{if(torrent)runTorrentInstall();else runSelectedIsoInstall(uri,sha);}finally{worker=null;releaseWakeLocks();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(startId);}},"OpenDeck-Kali-install");
  worker.start();
  return START_NOT_STICKY;
 }
 private void runSelectedIsoInstall(Uri uri,String sha){
  String stage="prepare installation directory";
  try{
   RootfsLayout layout=new RootfsLayout(getFilesDir().toPath());
   stage="create installation directory";layout.create();
   stage="open selected ISO";
   InstallResult result;
   try(ParcelFileDescriptor pfd=getContentResolver().openFileDescriptor(uri,"r")){
    if(pfd==null)throw new IOException("Android could not open the selected ISO descriptor");
    try(ParcelFileDescriptor.AutoCloseInputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(pfd)){
     FileChannel channel=stream.getChannel();
     stage="verify, extract and activate selected ISO";
     result=new InstallCoordinator(layout).installSelectedIso(ByteSource.of(channel),sha,this::publish);
    }
   }
   publish(new InstallProgress(InstallState.READY,1,1,"Rootfs de Kali instalado en "+result.rootfs),0,null);
  }catch(Exception e){publishFailure(stage,e);}
 }
 private void runTorrentInstall(){
  Path iso=null;
  String stage="prepare installation directory";
  try{
   RootfsLayout layout=new RootfsLayout(getFilesDir().toPath());
   stage="create installation directory";layout.create();
   long minimum=KaliIso.ISO_BYTES+1024L*1024*1024;
   stage="check available storage";
   long free=layout.base.toFile().getUsableSpace();
   if(free<minimum)throw new IOException("Espacio insuficiente para descargar el ISO de Kali de 4,29 GB. Se necesitan al menos "+minimum+" bytes antes de descargar.");
   publish(new InstallProgress(InstallState.PREFLIGHT,0,0,"Comprobando espacio y preparando el torrent oficial de Kali"),0,null);
   stage="download official Kali torrent";
   KaliTorrentDownloader downloader=new KaliTorrentDownloader();
   iso=downloader.download(layout.downloads,(done,total,speed,peers,seeds,torrentState,trackerAlerts)->publish(
    new InstallProgress(InstallState.DOWNLOADING,done,total,"Descargando Kali 2026.4 ARM64 oficial por BitTorrent"),
    speed,null,peers,seeds));
   stage="verify official ISO SHA-256 and inspect image";
   publish(new InstallProgress(InstallState.VERIFYING,0,iso.toFile().length(),"Verificando el SHA-256 oficial de Kali"),0,null);
   InstallResult result;
   stage="extract, validate and activate Kali rootfs";
   try(FileChannel channel=FileChannel.open(iso,StandardOpenOption.READ)){
    result=new InstallCoordinator(layout).installSelectedIso(ByteSource.of(channel),KaliIso.SHA256,this::publish);
   }
   stage="install PRoot runtime engine";
   String prootNote="";try{ProotInstaller.ensureInstalled(layout.nativeDir,null);}catch(Exception prootFailure){prootNote=" (PRoot runtime pending: "+safeMessage(prootFailure)+")";}
   stage="install guest scripts and first-boot customization";
   try{
    ScriptInstaller.ensureInstalled(layout.scripts);
    GuestExecutor.execute(getFilesDir().toPath(),"bash /opendeck/"+ShellLibrary.FIRSTBOOT,60000,null);
   }catch(Exception scriptFailure){prootNote+=" (guest scripts pending: "+safeMessage(scriptFailure)+")";}
   stage="save post-install cleanup offer";
   getSharedPreferences("opendeck_installer",MODE_PRIVATE).edit().putString("pending_iso_delete",iso.toString()).apply();
   publish(new InstallProgress(InstallState.READY,1,1,"Rootfs de Kali activado en "+result.rootfs+prootNote),0,iso.toString());
  }catch(Exception e){publishFailure(stage,e);}
 }
 private void publishFailure(String stage,Exception e){
  StringWriter trace=new StringWriter();
  e.printStackTrace(new PrintWriter(trace));
  String message=(e instanceof InterruptedIOException?"Instalación cancelada":"La instalación falló")
    +"\nStage: "+stage+"\nCause: "+e.getClass().getName()
    +(e.getMessage()==null?"":": "+e.getMessage())
    +"\n\nFull exception:\n"+trace;
  InstallState state=Thread.currentThread().isInterrupted()?InstallState.CANCELLED:InstallState.FAILED;
  android.content.SharedPreferences saved=getSharedPreferences("opendeck_installer",MODE_PRIVATE);
  boolean keepTorrentProgress=stage.contains("torrent");
  long done=keepTorrentProgress?saved.getLong("last_done",0):0;
  long total=keepTorrentProgress?saved.getLong("last_total",0):0;
  long speed=keepTorrentProgress?saved.getLong("last_speed",0):0;
  int peers=keepTorrentProgress?saved.getInt("last_peers",0):0;
  int seeds=keepTorrentProgress?saved.getInt("last_seeds",0):0;
  publish(new InstallProgress(state,done,total,message),speed,null,peers,seeds);
 }
 private void publish(InstallProgress p){publish(p,0,null);}
 private void publish(InstallProgress p,long speed,String isoPath){publish(p,speed,isoPath,0,0);}
 private void publish(InstallProgress p,long speed,String isoPath,int peers,int seeds){
  latest.set(p);
  getSharedPreferences("opendeck_installer",MODE_PRIVATE).edit()
   .putString("last_state",p.state.name()).putString("last_detail",p.detail)
   .putLong("last_done",p.completed).putLong("last_total",p.total).putLong("last_speed",speed)
   .putInt("last_peers",peers).putInt("last_seeds",seeds).apply();
  Intent update=new Intent(ACTION_PROGRESS).setPackage(getPackageName()).putExtra(EXTRA_STATE,p.state.name()).putExtra(EXTRA_DETAIL,p.detail).putExtra(EXTRA_DONE,p.completed).putExtra(EXTRA_TOTAL,p.total).putExtra(EXTRA_SPEED,speed)
   .putExtra(EXTRA_PEERS,peers).putExtra(EXTRA_SEEDS,seeds);
  if(isoPath!=null)update.putExtra(EXTRA_ISO_PATH,isoPath);
  sendBroadcast(update);
  boolean ongoing=p.state!=InstallState.READY&&p.state!=InstallState.FAILED&&p.state!=InstallState.CANCELLED;
  NotificationManager manager=getSystemService(NotificationManager.class);
  manager.notify(NOTIFICATION_ID,notification(p.detail,p.completed,p.total,ongoing,speed));
 }
 private Notification notification(String text,long done,long total,boolean ongoing,long speed){
  String channel="opendeck_install";
  NotificationManager manager=getSystemService(NotificationManager.class);
  if(Build.VERSION.SDK_INT>=26&&manager.getNotificationChannel(channel)==null)manager.createNotificationChannel(new NotificationChannel(channel,"OpenDeck installation",NotificationManager.IMPORTANCE_LOW));
  Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,channel):new Notification.Builder(this);
  Intent cancel=new Intent(this,InstallService.class).setAction(ACTION_CANCEL);
  PendingIntent pi=PendingIntent.getService(this,43,cancel,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
  String detail=text;
  if(speed>0)detail+=" · "+humanRate(speed);
  b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("OpenDeck · Kali ARM64").setContentText(detail).setOngoing(ongoing);
  if(total>0)b.setProgress(100,(int)Math.min(100,done*100/total),false);else b.setProgress(0,0,true);
  if(ongoing)b.addAction(new Notification.Action.Builder(null,"Cancel",pi).build());
  return b.build();
 }
 private static String humanRate(long bytes){if(bytes>=1024L*1024)return String.format(java.util.Locale.ROOT,"%.1f MiB/s",bytes/1048576d);return String.format(java.util.Locale.ROOT,"%.0f KiB/s",bytes/1024d);}
 private static String safeMessage(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
 @SuppressWarnings("deprecation")
 private void acquireWakeLocks(){
  if(wakeLock!=null&&wakeLock.isHeld())return;
  android.os.PowerManager pm=getSystemService(android.os.PowerManager.class);
  if(pm!=null){wakeLock=pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"opendeck:install");wakeLock.acquire();}
  android.net.wifi.WifiManager wifi=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
  if(wifi!=null){wifiLock=wifi.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,"opendeck:install-wifi");wifiLock.acquire();}
 }
 private void releaseWakeLocks(){
  if(wakeLock!=null&&wakeLock.isHeld()){wakeLock.release();wakeLock=null;}
  if(wifiLock!=null&&wifiLock.isHeld()){wifiLock.release();wifiLock=null;}
 }
 @Override public void onDestroy(){releaseWakeLocks();Thread t=worker;if(t!=null)t.interrupt();super.onDestroy();}
 @Override public android.os.IBinder onBind(Intent intent){return null;}
}
