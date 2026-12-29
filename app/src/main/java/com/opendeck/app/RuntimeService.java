package com.opendeck.app;
import android.app.Service;import android.content.Intent;import android.os.IBinder;
public final class RuntimeService extends Service {
 @Override public void onCreate(){super.onCreate();startForeground(41,NotificationFactory.create(this,"OpenDeck Linux runtime is ready"));}
 @Override public int onStartCommand(Intent intent,int flags,int id){return START_NOT_STICKY;}
 @Override public void onDestroy(){stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
 @Override public IBinder onBind(Intent intent){return null;}
}