package com.opendeck.app;
import android.app.*;import android.content.Intent;import android.os.IBinder;
import java.io.IOException;import java.nio.file.Path;import java.util.List;import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Foreground service that owns the live Kali session and its terminal. */
public final class RuntimeService extends Service {
 public static final String ACTION_START="com.opendeck.app.RUNTIME_START", ACTION_STOP="com.opendeck.app.RUNTIME_STOP",
  ACTION_ATTACH="com.opendeck.app.RUNTIME_ATTACH", ACTION_INPUT="com.opendeck.app.RUNTIME_INPUT", ACTION_EVENT="com.opendeck.app.RUNTIME_EVENT";
 public static final String EXTRA_EVENT_TYPE="event_type", EXTRA_TEXT="text", EXTRA_SEQ="seq", EXTRA_SESSION_STATE="session_state", EXTRA_MESSAGE="message";
 public static final String EVENT_PROOT="proot", EVENT_OUTPUT="output", EVENT_STATE="state", EVENT_ERROR="error";
 private static final int NOTIFICATION_ID=41;
 private static final int OUTPUT_BUFFER_LIMIT=256*1024;
 private final RuntimeSupervisor supervisor=new RuntimeSupervisor();
 private final StringBuilder output=new StringBuilder();
 private final AtomicLong sequence=new AtomicLong();
 private volatile RuntimeSession session;
 private volatile Thread worker;
 private android.os.PowerManager.WakeLock wakeLock;
 private android.net.wifi.WifiManager.WifiLock wifiLock;
 @Override public void onCreate(){super.onCreate();startForeground(NOTIFICATION_ID,NotificationFactory.create(this,"Starting Kali session…"));acquireWakeLocks();}
 @SuppressWarnings("deprecation")
 private void acquireWakeLocks(){
  android.os.PowerManager pm=getSystemService(android.os.PowerManager.class);
  if(pm!=null){wakeLock=pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"opendeck:runtime");wakeLock.acquire();}
  android.net.wifi.WifiManager wifi=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
  if(wifi!=null){wifiLock=wifi.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,"opendeck:runtime-wifi");wifiLock.acquire();}
 }
 @Override public void onDestroy(){
  if(wakeLock!=null&&wakeLock.isHeld())wakeLock.release();
  if(wifiLock!=null&&wifiLock.isHeld())wifiLock.release();
  stopSession();supervisor.close();super.onDestroy();
 }
 @Override public int onStartCommand(Intent intent,int flags,int startId){
  String action=intent==null?null:intent.getAction();
  if(ACTION_STOP.equals(action)){stopSession();return START_NOT_STICKY;}
  if(ACTION_INPUT.equals(action)){String text=intent.getStringExtra(EXTRA_TEXT);if(text!=null)sendInput(text);return START_NOT_STICKY;}
  if(ACTION_ATTACH.equals(action)){
   replayBuffer();
   if(worker==null||!worker.isAlive())stopSelf(startId);
   return START_NOT_STICKY;
  }
  if(ACTION_START.equals(action)){
   if(worker!=null&&worker.isAlive()){replayBuffer();return START_NOT_STICKY;}
   worker=new Thread(()->runSession(),"OpenDeck-runtime");
   worker.start();
   return START_NOT_STICKY;
  }
  stopSelf(startId);return START_NOT_STICKY;
 }
 private void runSession(){
  String stage="prepare Kali session";
  try{
   RootfsLayout layout=new RootfsLayout(getFilesDir().toPath());
   Path rootfs=layout.current;
   CapabilityProbe probe=new CapabilityProbe();
   if(!probe.supportsArm64())throw new IOException("This device is not ARM64");
   stage="check installed Kali";broadcast(EVENT_PROOT,"Checking installed Kali rootfs");
   if(!probe.hasRootfs(rootfs))throw new IOException("Kali is not installed yet; install it from the main screen first");
   stage="install PRoot engine";
   Path proot=ProotInstaller.ensureInstalled(layout.nativeDir,stage1->broadcast(EVENT_PROOT,stage1));
   Path cache=getCacheDir().toPath();
   ScriptInstaller.ensureInstalled(layout.scripts);
   Map<String,String>hostEnvironment=ProotInstaller.hostEnvironment(layout.nativeDir,cache);
   stage="start Kali session";
   List<String[]>binds=new MountPlanner().plan(cache.toFile(),getExternalFilesDir(null),layout.scripts.toFile());
   session=supervisor.start(proot,rootfs,binds,hostEnvironment);
   broadcast(EVENT_STATE,"RUNNING");
   notifyRunning();
   stage="stream terminal";
   PtyBridge terminal=session.terminal;
   byte[]buffer=new byte[8192];
   while(session.state==RuntimeState.RUNNING||session.state==RuntimeState.STOPPING){
    int n;
    try{n=terminal.read(buffer);}
    catch(IOException readFailure){broadcast(EVENT_ERROR,"Terminal read failed: "+readFailure.getMessage());break;}
    if(n<=0)break;
    appendOutput(new String(buffer,0,n,java.nio.charset.StandardCharsets.UTF_8));
   }
   // Drain exit status from the waiter thread.
   for(int i=0;i<200&&(session.state==RuntimeState.RUNNING||session.state==RuntimeState.STOPPING);i++){Thread.sleep(10);}
   broadcast(EVENT_STATE,session.state.name()+(session.exitCode!=null?" (exit "+session.exitCode+")":session.failure!=null?" "+session.failure.getMessage():""));
   stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
  }catch(Exception e){
   String message=(e instanceof java.io.InterruptedIOException||Thread.currentThread().isInterrupted()?"Kali session cancelled":"Kali session failed")
    +"\nStage: "+stage+"\n"+e.getClass().getName()+(e.getMessage()==null?"":": "+e.getMessage());
   broadcast(EVENT_ERROR,message);broadcast(EVENT_STATE,"FAILED");
   stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
  }finally{worker=null;}
 }
 private void stopSession(){
  RuntimeSession s=session;
  try{supervisor.stop();}catch(RuntimeFailure ignored){}
  if(s!=null&&s.terminal!=null)s.terminal.close();
 }
 private void sendInput(String text){
  RuntimeSession s=session;
  if(s==null||s.terminal==null||s.state!=RuntimeState.RUNNING)return;
  try{s.terminal.write(text);}catch(IOException ignored){}
 }
 private synchronized void appendOutput(String text){
  output.append(text);
  if(output.length()>OUTPUT_BUFFER_LIMIT)output.delete(0,output.length()-OUTPUT_BUFFER_LIMIT);
  broadcast(EVENT_OUTPUT,text);
 }
 private synchronized void replayBuffer(){
  broadcast(EVENT_STATE,session==null?"STARTING":session.state.name());
  String snapshot=output.toString();
  if(!snapshot.isEmpty())broadcast(EVENT_OUTPUT,snapshot);
 }
 private void broadcast(String type,String text){
  Intent event=new Intent(ACTION_EVENT).setPackage(getPackageName())
   .putExtra(EXTRA_EVENT_TYPE,type).putExtra(EXTRA_SEQ,sequence.incrementAndGet()).putExtra(EXTRA_TEXT,text);
  sendBroadcast(event);
 }
 private void notifyRunning(){
  android.app.NotificationManager manager=getSystemService(android.app.NotificationManager.class);
  manager.notify(NOTIFICATION_ID,NotificationFactory.create(this,"Kali Linux session running"));
 }
 @Override public IBinder onBind(Intent intent){return null;}
}
