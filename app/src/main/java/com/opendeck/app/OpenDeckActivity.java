package com.opendeck.app;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.io.File;

public final class OpenDeckActivity extends Activity {
 private static final int PICK_ISO=701;
 private TextView status,selected,progressText;
 private ProgressBar progress;
 private Uri selectedUri;
 private Button install,cancel;
 private boolean receiverRegistered;
 private final BroadcastReceiver updates=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
  String state=i.getStringExtra(InstallService.EXTRA_STATE),detail=i.getStringExtra(InstallService.EXTRA_DETAIL);
  long done=i.getLongExtra(InstallService.EXTRA_DONE,0),total=i.getLongExtra(InstallService.EXTRA_TOTAL,0);
  progressText.setText((state==null?"":state+" · ")+(detail==null?"":detail));
  progress.setIndeterminate(total<=0);if(total>0)progress.setProgress((int)Math.min(100,done*100/total));
  if("READY".equals(state)||"FAILED".equals(state)||"CANCELLED".equals(state)){install.setEnabled(selectedUri!=null);cancel.setEnabled(false);refreshStatus();}
 }};
 @Override public void onCreate(Bundle state){super.onCreate(state);
  LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(32,40,32,32);
  TextView title=new TextView(this);title.setText("OpenDeck");title.setTextSize(28);root.addView(title);
  TextView subtitle=new TextView(this);subtitle.setText("Kali Linux ARM64 · Live ISO installer");root.addView(subtitle);
  status=new TextView(this);status.setPadding(0,24,0,20);root.addView(status);
  Button choose=new Button(this);choose.setText("Elegir ISO");root.addView(choose);choose.setOnClickListener(v->chooseIso());
  selected=new TextView(this);selected.setText("No ISO selected");selected.setPadding(0,12,0,12);root.addView(selected);
  TextView checksum=new TextView(this);checksum.setText("Official SHA-256 (Kali 2026.4 ARM64):\n"+KaliIso.SHA256);root.addView(checksum);
  install=new Button(this);install.setText("Instalar Kali desde ISO");install.setEnabled(false);root.addView(install);install.setOnClickListener(v->startInstall());
  cancel=new Button(this);cancel.setText("Cancelar instalación");cancel.setEnabled(false);root.addView(cancel);cancel.setOnClickListener(v->{startService(new Intent(this,InstallService.class).setAction(InstallService.ACTION_CANCEL));cancel.setEnabled(false);});
  progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);root.addView(progress);
  progressText=new TextView(this);root.addView(progressText);
  setContentView(root);
  try{new InstallRecovery().recover(new RootfsLayout(getFilesDir().toPath()));}catch(Exception e){status.setText("Recovery error: "+safe(e));}
  refreshStatus();
 }
 private void chooseIso(){
  Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("application/octet-stream");i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/x-iso9660-image","application/octet-stream"});i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);startActivityForResult(i,PICK_ISO);
 }
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==PICK_ISO&&result==RESULT_OK&&data!=null&&data.getData()!=null){
  selectedUri=data.getData();try{getContentResolver().takePersistableUriPermission(selectedUri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
  String name=selectedUri.getLastPathSegment();selected.setText("Selected: "+(name==null?selectedUri.toString():name));
  install.setEnabled(true);
 }}
 private void startInstall(){
  if(selectedUri==null)return;
  Intent service=new Intent(this,InstallService.class).setAction(InstallService.ACTION_INSTALL).putExtra(InstallService.EXTRA_URI,selectedUri.toString()).putExtra(InstallService.EXTRA_SHA,KaliIso.SHA256);
  if(Build.VERSION.SDK_INT>=26)startForegroundService(service);else startService(service);
  install.setEnabled(false);cancel.setEnabled(true);progress.setIndeterminate(true);progressText.setText("Starting foreground installation service…");
 }
 @Override protected void onResume(){super.onResume();IntentFilter f=new IntentFilter(InstallService.ACTION_PROGRESS);if(Build.VERSION.SDK_INT>=33)registerReceiver(updates,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(updates,f);receiverRegistered=true;}
 @Override protected void onPause(){if(receiverRegistered){unregisterReceiver(updates);receiverRegistered=false;}super.onPause();}
 private void refreshStatus(){File rootfs=new File(getFilesDir(),"kali/rootfs");status.setText(rootfs.isDirectory()?"Kali rootfs exists. Runtime readiness is separate.":"Kali rootfs is not installed.");}
 private static String safe(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
}
