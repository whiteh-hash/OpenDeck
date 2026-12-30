package com.opendeck.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
public final class InstallService extends Service {
 public static final String ACTION_INSTALL="com.opendeck.app.INSTALL_ISO", ACTION_INSTALL_TORRENT="com.opendeck.app.INSTALL_KALI_TORRENT", ACTION_CANCEL="com.opendeck.app.CANCEL_INSTALL", ACTION_PROGRESS="com.opendeck.app.INSTALL_PROGRESS";
 public static final String EXTRA_URI="iso_uri", EXTRA_SHA="iso_sha256", EXTRA_STATE="state", EXTRA_DETAIL="detail", EXTRA_DONE="done", EXTRA_TOTAL="total", EXTRA_SPEED="speed", EXTRA_ISO_PATH="iso_path", EXTRA_PEERS="peers", EXTRA_SEEDS="seeds", EXTRA_TORRENT_STATE="torrent_state", EXTRA_TRACKER_ALERTS="tracker_alerts";
 static final String PREF_SELECTED_ISO_URI="selected_iso_uri";
 private static final int NOTIFICATION_ID=42;
 private static final long MIN_PUBLISH_INTERVAL_NANOS=250_000_000L;
 private String lastPublishedState;
 private long lastPublishNanos;
 private volatile Thread worker;
 private volatile boolean runningTorrent;
 private volatile String lastState;
 private PowerManager.WakeLock wakeLock;
 @Override public int onStartCommand(Intent intent,int flags,int startId){
  if(intent!=null&&ACTION_CANCEL.equals(intent.getAction())){Thread t=worker;if(t!=null)t.interrupt();return START_NOT_STICKY;}
  if(intent==null||(!ACTION_INSTALL.equals(intent.getAction())&&!ACTION_INSTALL_TORRENT.equals(intent.getAction()))){stopSelf(startId);return START_NOT_STICKY;}
  startForeground(NOTIFICATION_ID,notification("Preparing Kali installation",0,0,true,0));
  if(worker!=null&&worker.isAlive())return runningTorrent?START_REDELIVER_INTENT:START_NOT_STICKY;
  boolean torrent=ACTION_INSTALL_TORRENT.equals(intent.getAction());
  String uriText=torrent?null:intent.getStringExtra(EXTRA_URI);
  if(!torrent&&uriText==null)uriText=getSharedPreferences("opendeck_installer",MODE_PRIVATE).getString(PREF_SELECTED_ISO_URI,null);
  if(!torrent&&uriText==null){stopSelf(startId);return START_NOT_STICKY;}
  Uri uri=torrent?null:Uri.parse(uriText);
  String requestedSha=intent.getStringExtra(EXTRA_SHA);
  String sha=!torrent&&requestedSha==null?KaliIso.SHA256:requestedSha;
  acquireWakeLock();
  runningTorrent=torrent;
  worker=new Thread(()->{try{if(torrent)runTorrentInstall();else runSelectedIsoInstall(uri,sha);}finally{worker=null;releaseWakeLock();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(startId);}},"OpenDeck-Kali-install");
  worker.start();
  // A killed process redelivers the torrent intent so libtorrent resumes from the
  // partial pieces already on disk; a manual ISO install is not auto-restarted.
  return torrent?START_REDELIVER_INTENT:START_NOT_STICKY;
 }
 private void runSelectedIsoInstall(Uri uri,String sha){
  String stage="prepare installation directory";
  try{
   RootfsLayout layout=new RootfsLayout(getFilesDir().toPath());
   stage="create installation directory";layout.create();
   getSharedPreferences("opendeck_installer",MODE_PRIVATE).edit().putString(PREF_SELECTED_ISO_URI,uri.toString()).apply();
   stage="open selected ISO";
   InstallResult result;
   try(ParcelFileDescriptor pfd=getContentResolver().openFileDescriptor(uri,"r")){
    if(pfd==null)throw new IOException("Android could not open the selected ISO descriptor");
    try(ParcelFileDescriptor.AutoCloseInputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(pfd)){
     FileChannel channel=stream.getChannel();
     stage="verify, extract and activate selected ISO";
     result=new InstallCoordinator(layout).installSelectedIso(ByteSource.of(channel),sha,KaliIso.ROOTFS_ON_DISK_BYTES,this::publish);
    }
   }
   publish(new InstallProgress(InstallState.READY,1,1,"Kali rootfs installed at "+result.rootfs),0,null);
  }catch(Exception e){publishFailure(stage,e);}
 }
 private void runTorrentInstall(){
  Path iso=null;
  String verifiedIsoSha=null;
  String stage="prepare installation directory";
  try{
   RootfsLayout layout=new RootfsLayout(getFilesDir().toPath());
   stage="create installation directory";layout.create();
   publish(new InstallProgress(InstallState.PREFLIGHT,0,0,"Checking storage and cached official Kali ISO"),0,null);
   Path cachedIso=layout.downloads.resolve(KaliIso.FILE_NAME);
   if(Files.isRegularFile(cachedIso)&&Files.size(cachedIso)==KaliIso.ISO_BYTES){
    stage="verify cached official ISO SHA-256";
    String candidateSha=new Sha256Verifier().digest(cachedIso);
    if(KaliIso.SHA256.equalsIgnoreCase(candidateSha)){iso=cachedIso;verifiedIsoSha=candidateSha;}
   }
   // A retained ISO does not need another 4 GiB of free space on reinstall.
   long minimum=(iso==null?KaliIso.ISO_BYTES:0)+KaliIso.ROOTFS_ON_DISK_BYTES+512L*1024*1024;
   stage="check available storage";
   long free=layout.base.toFile().getUsableSpace();
   if(free<minimum)throw new IOException("Insufficient free storage for the Kali download and installation. Need at least "+minimum+" bytes free; available "+free+" bytes.");
   if(iso==null){
    stage="download or resume official Kali torrent";
    publish(new InstallProgress(InstallState.DOWNLOADING,0,KaliIso.ISO_BYTES,"Downloading or resuming official Kali 2026.4 ARM64 via BitTorrent"),0,null);
    KaliTorrentDownloader downloader=new KaliTorrentDownloader();
    iso=downloader.download(layout.downloads,(done,total,speed,peers,seeds,torrentState,trackerAlerts)->publish(
     new InstallProgress(InstallState.DOWNLOADING,done,total,"Downloading official Kali 2026.4 ARM64 via BitTorrent"),
     speed,null,peers,seeds,torrentState,trackerAlerts));
   }else{
    publish(new InstallProgress(InstallState.VERIFYING,KaliIso.ISO_BYTES,KaliIso.ISO_BYTES,"Using verified cached Kali ISO"),0,null);
   }
   stage="verify official ISO SHA-256 and inspect image";
   publish(new InstallProgress(InstallState.VERIFYING,0,iso.toFile().length(),"Verifying official Kali SHA-256"),0,null);
   InstallResult result;
   stage="extract, validate and activate Kali rootfs";
   try(FileChannel channel=FileChannel.open(iso,StandardOpenOption.READ)){
    InstallCoordinator coordinator=new InstallCoordinator(layout);
    if(verifiedIsoSha!=null)result=coordinator.installVerifiedSelectedIso(ByteSource.of(channel),KaliIso.SHA256,verifiedIsoSha,KaliIso.ROOTFS_ON_DISK_BYTES,this::publish);
    else result=coordinator.installSelectedIso(ByteSource.of(channel),KaliIso.SHA256,KaliIso.ROOTFS_ON_DISK_BYTES,this::publish);
   }
   stage="keep downloaded ISO for reinstall";
   // Do not offer or perform automatic post-install deletion: the verified ISO is
   // the resume point for the next rootfs installation.
   getSharedPreferences("opendeck_installer",MODE_PRIVATE).edit().remove("pending_iso_delete").apply();
   publish(new InstallProgress(InstallState.READY,1,1,"Kali rootfs activated at "+result.rootfs+"; ISO kept for reinstall"),0,iso.toString());
  }catch(Exception e){publishFailure(stage,e);}
 }
 private void publishFailure(String stage,Exception e){
  StringWriter trace=new StringWriter();
  e.printStackTrace(new PrintWriter(trace));
  String message=(e instanceof InterruptedIOException?"Installation cancelled":"Installation failed")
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
  String torrentState=keepTorrentProgress?saved.getString("last_torrent_state",""):"";
  String alerts=keepTorrentProgress?saved.getString("last_tracker_alerts",""):"";
  publish(new InstallProgress(state,done,total,message),speed,null,peers,seeds,torrentState,alerts);
 }
 private void acquireWakeLock(){
  if(wakeLock==null){PowerManager pm=getSystemService(PowerManager.class);if(pm==null)return;wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"OpenDeck:install");}
  if(!wakeLock.isHeld())wakeLock.acquire(6L*60*60*1000);
 }
 private void releaseWakeLock(){try{if(wakeLock!=null&&wakeLock.isHeld())wakeLock.release();}catch(RuntimeException ignored){}}
 private void publish(InstallProgress p){publish(p,0,null);}
 private void publish(InstallProgress p,long speed,String isoPath){publish(p,speed,isoPath,0,0,"","");}
 private void publish(InstallProgress p,long speed,String isoPath,int peers,int seeds,String torrentState,String trackerAlerts){
  boolean terminal=p.state==InstallState.READY||p.state==InstallState.FAILED||p.state==InstallState.CANCELLED;
  long now=System.nanoTime();
  // Coalesce intermediate Android side effects; terminal states must always be delivered.
  if(!terminal&&p.state.name().equals(lastPublishedState)&&now-lastPublishNanos<MIN_PUBLISH_INTERVAL_NANOS)return;
  lastState=p.state.name();
  getSharedPreferences("opendeck_installer",MODE_PRIVATE).edit()
   .putString("last_state",p.state.name()).putString("last_detail",p.detail)
   .putLong("last_done",p.completed).putLong("last_total",p.total).putLong("last_speed",speed)
   .putInt("last_peers",peers).putInt("last_seeds",seeds)
   .putString("last_torrent_state",torrentState).putString("last_tracker_alerts",trackerAlerts).apply();
  Intent update=new Intent(ACTION_PROGRESS).setPackage(getPackageName()).putExtra(EXTRA_STATE,p.state.name()).putExtra(EXTRA_DETAIL,p.detail).putExtra(EXTRA_DONE,p.completed).putExtra(EXTRA_TOTAL,p.total).putExtra(EXTRA_SPEED,speed)
   .putExtra(EXTRA_PEERS,peers).putExtra(EXTRA_SEEDS,seeds).putExtra(EXTRA_TORRENT_STATE,torrentState).putExtra(EXTRA_TRACKER_ALERTS,trackerAlerts);
  if(isoPath!=null)update.putExtra(EXTRA_ISO_PATH,isoPath);
  sendBroadcast(update);
  boolean ongoing=p.state!=InstallState.READY&&p.state!=InstallState.FAILED&&p.state!=InstallState.CANCELLED;
  NotificationManager manager=getSystemService(NotificationManager.class);
  manager.notify(NOTIFICATION_ID,notification(p.detail,p.completed,p.total,ongoing,speed));
  lastPublishedState=p.state.name();
  // Measure after Android work so a slow notification cannot defeat throttling.
  lastPublishNanos=System.nanoTime();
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
 @Override public void onTaskRemoved(Intent rootIntent){android.util.Log.w("OpenDeck","install task removed; service continues in state "+lastState);super.onTaskRemoved(rootIntent);}
 @Override public void onDestroy(){Thread t=worker;if(t!=null)t.interrupt();releaseWakeLock();android.util.Log.w("OpenDeck","install service destroyed in state "+lastState);super.onDestroy();}
 @Override public android.os.IBinder onBind(Intent intent){return null;}
}
