package com.opendeck.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.io.File;

public final class OpenDeckActivity extends Activity {
 private static final int PICK_ISO=701;
 private TextView status,selected,progressText;
 private Button copyError;
 private ProgressBar progress;
 private Uri selectedUri;
 private Button install,cancel,selectedInstall;
 private boolean receiverRegistered;
 private String lastOfferedIso;
 private final BroadcastReceiver updates=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
  String state=i.getStringExtra(InstallService.EXTRA_STATE),detail=i.getStringExtra(InstallService.EXTRA_DETAIL);
  long done=i.getLongExtra(InstallService.EXTRA_DONE,0),total=i.getLongExtra(InstallService.EXTRA_TOTAL,0),speed=i.getLongExtra(InstallService.EXTRA_SPEED,0);
  progressText.setText((state==null?"":state+" · ")+(detail==null?"":detail)+(speed>0?" · "+humanRate(speed):""));
  progress.setIndeterminate(total<=0);if(total>0)progress.setProgress((int)Math.min(100,done*100/total));
  copyError.setVisibility("FAILED".equals(state)?View.VISIBLE:View.GONE);
  if("READY".equals(state)||"FAILED".equals(state)||"CANCELLED".equals(state)){
   install.setEnabled(true);selectedInstall.setEnabled(selectedUri!=null);cancel.setEnabled(false);refreshStatus();
   String path=i.getStringExtra(InstallService.EXTRA_ISO_PATH);if("READY".equals(state)&&path!=null)offerIsoDeletion(path);
  }
 }};
 @Override public void onCreate(Bundle state){super.onCreate(state);
  LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(32,40,32,32);
  TextView title=new TextView(this);title.setText("OpenDeck");title.setTextSize(28);root.addView(title);
  TextView subtitle=new TextView(this);subtitle.setText("Kali Linux ARM64 · Live 2026.4");root.addView(subtitle);
  status=new TextView(this);status.setPadding(0,24,0,20);root.addView(status);
  install=new Button(this);install.setText("Instalar Kali");root.addView(install);install.setOnClickListener(v->confirmNetworkAndInstall());
  Button choose=new Button(this);choose.setText("Elegir ISO (opción manual)");root.addView(choose);choose.setOnClickListener(v->chooseIso());
  selected=new TextView(this);selected.setText("No ISO selected");selected.setPadding(0,12,0,12);root.addView(selected);
  TextView checksum=new TextView(this);checksum.setText("SHA-256 oficial Kali 2026.4 ARM64:\n"+KaliIso.SHA256);root.addView(checksum);
  selectedInstall=new Button(this);selectedInstall.setText("Instalar ISO seleccionado");selectedInstall.setEnabled(false);selectedInstall.setVisibility(View.GONE);root.addView(selectedInstall);selectedInstall.setOnClickListener(v->startSelectedIsoInstall());
  cancel=new Button(this);cancel.setText("Cancelar instalación");cancel.setEnabled(false);root.addView(cancel);cancel.setOnClickListener(v->{startService(new Intent(this,InstallService.class).setAction(InstallService.ACTION_CANCEL));cancel.setEnabled(false);});
  progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);root.addView(progress);
  progressText=new TextView(this);root.addView(progressText);
  copyError=new Button(this);copyError.setText("Copiar error completo");copyError.setVisibility(View.GONE);root.addView(copyError);
  copyError.setOnClickListener(v->{android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);cm.setPrimaryClip(ClipData.newPlainText("OpenDeck installation error",progressText.getText()));Toast.makeText(this,"Error copiado",Toast.LENGTH_SHORT).show();});
  setContentView(root);
  try{new InstallRecovery().recover(new RootfsLayout(getFilesDir().toPath()));}catch(Exception e){status.setText("Recovery error: "+safe(e));}
  refreshStatus();
 }
 private void confirmNetworkAndInstall(){
  ConnectivityManager cm=getSystemService(ConnectivityManager.class);
  if(cm!=null&&cm.isActiveNetworkMetered()){
   new AlertDialog.Builder(this).setTitle("Uso de datos móviles")
    .setMessage("Kali Live ARM64 ocupa 4.291.895.296 bytes (aprox. 4,0 GiB). Esta conexión es medida y la descarga puede consumir varios GB. ¿Continuar?")
    .setNegativeButton("Cancelar",null).setPositiveButton("Continuar", (d,w)->startTorrentInstall()).show();
  }else startTorrentInstall();
 }
 private void startTorrentInstall(){
  Intent service=new Intent(this,InstallService.class).setAction(InstallService.ACTION_INSTALL_TORRENT);
  startInstallService(service);
 }
 private void chooseIso(){
  Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("application/octet-stream");i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/x-iso9660-image","application/octet-stream"});i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);startActivityForResult(i,PICK_ISO);
 }
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==PICK_ISO&&result==RESULT_OK&&data!=null&&data.getData()!=null){
  selectedUri=data.getData();try{getContentResolver().takePersistableUriPermission(selectedUri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
  String name=selectedUri.getLastPathSegment();selected.setText("Selected: "+(name==null?selectedUri.toString():name));
  selectedInstall.setVisibility(View.VISIBLE);selectedInstall.setEnabled(true);
 }}
 private void startSelectedIsoInstall(){
  if(selectedUri==null)return;
  Intent service=new Intent(this,InstallService.class).setAction(InstallService.ACTION_INSTALL).putExtra(InstallService.EXTRA_URI,selectedUri.toString()).putExtra(InstallService.EXTRA_SHA,KaliIso.SHA256);
  startInstallService(service);
 }
 private void startInstallService(Intent service){
  if(Build.VERSION.SDK_INT>=26)startForegroundService(service);else startService(service);
  install.setEnabled(false);selectedInstall.setEnabled(false);cancel.setEnabled(true);progress.setIndeterminate(true);progressText.setText("Starting foreground installation service…");
 }
 private void offerIsoDeletion(String path){
  if(path.equals(lastOfferedIso))return;lastOfferedIso=path;
  File iso=new File(path);
  try{
   String root=new File(getFilesDir(),"kali/downloads").getCanonicalPath()+File.separator;
   if(!iso.getCanonicalPath().startsWith(root)||!KaliIso.FILE_NAME.equals(iso.getName())||!iso.isFile()){clearPendingIsoOffer();return;}
  }catch(Exception e){return;}
  new AlertDialog.Builder(this).setTitle("Kali activado")
   .setMessage("Kali ya está activado. ¿Quieres borrar el ISO descargado para liberar aproximadamente 4,0 GiB?")
   .setNegativeButton("Conservar ISO",(d,w)->clearPendingIsoOffer())
   .setPositiveButton("Borrar ISO",(d,w)->{boolean deleted=iso.delete();clearPendingIsoOffer();if(deleted)Toast.makeText(this,"ISO eliminado; Kali permanece instalado.",Toast.LENGTH_LONG).show();else Toast.makeText(this,"No se pudo borrar el ISO.",Toast.LENGTH_LONG).show();})
   .show();
 }
 @Override protected void onResume(){super.onResume();IntentFilter f=new IntentFilter(InstallService.ACTION_PROGRESS);if(Build.VERSION.SDK_INT>=33)registerReceiver(updates,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(updates,f);receiverRegistered=true;
  String pending=getSharedPreferences("opendeck_installer",MODE_PRIVATE).getString("pending_iso_delete",null);if(pending!=null)offerIsoDeletion(pending);
 }
 @Override protected void onPause(){if(receiverRegistered){unregisterReceiver(updates);receiverRegistered=false;}super.onPause();}
 private void clearPendingIsoOffer(){getSharedPreferences("opendeck_installer",MODE_PRIVATE).edit().remove("pending_iso_delete").apply();}
 private void refreshStatus(){File rootfs=new File(getFilesDir(),"kali/rootfs");status.setText(rootfs.isDirectory()?"Kali rootfs exists. Runtime readiness is separate.":"Kali rootfs is not installed.");}
 private static String humanRate(long bytes){if(bytes>=1024L*1024)return String.format(java.util.Locale.ROOT,"%.1f MiB/s",bytes/1048576d);return String.format(java.util.Locale.ROOT,"%.0f KiB/s",bytes/1024d);}
 private static String safe(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
}
