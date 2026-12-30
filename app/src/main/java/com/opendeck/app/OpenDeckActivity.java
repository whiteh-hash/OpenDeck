package com.opendeck.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.File;
import java.util.regex.Pattern;

public final class OpenDeckActivity extends Activity {
 private static final int PICK_ISO=701;
 private TextView status,selected,progressText,terminalStatus;
 private ImageView dragonLoader;
 private Button copyError,openKali,desktop,tools,send,stopSession;
 private ScrollView terminalScroll;
 private TextView terminalView;
 private EditText terminalInput;
 private LinearLayout terminalPanel;
 private Uri selectedUri;
 private Button install,cancel,selectedInstall;
 private boolean receiverRegistered,runtimeRegistered;
 private String lastOfferedIso;
 private final BroadcastReceiver updates=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
  String state=i.getStringExtra(InstallService.EXTRA_STATE),detail=i.getStringExtra(InstallService.EXTRA_DETAIL);
  long done=i.getLongExtra(InstallService.EXTRA_DONE,0),total=i.getLongExtra(InstallService.EXTRA_TOTAL,0),speed=i.getLongExtra(InstallService.EXTRA_SPEED,0);
  int peers=i.getIntExtra(InstallService.EXTRA_PEERS,0),seeds=i.getIntExtra(InstallService.EXTRA_SEEDS,0);
  progressText.setText(formatProgress(state,detail,done,total,speed,peers,seeds));
  showDragonLoader(state);
  copyError.setVisibility("FAILED".equals(state)?View.VISIBLE:View.GONE);
  if("READY".equals(state)||"FAILED".equals(state)||"CANCELLED".equals(state)){
   install.setEnabled(true);install.setText("FAILED".equals(state)?"Reintentar descarga":"Instalar Kali");selectedInstall.setEnabled(selectedUri!=null);cancel.setEnabled(false);refreshStatus();
   String path=i.getStringExtra(InstallService.EXTRA_ISO_PATH);if("READY".equals(state)&&path!=null)offerIsoDeletion(path);
  }
 }};
 private final BroadcastReceiver runtimeEvents=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
  String type=i.getStringExtra(RuntimeService.EXTRA_EVENT_TYPE),text=i.getStringExtra(RuntimeService.EXTRA_TEXT);
  if(type==null)return;
  if(RuntimeService.EVENT_OUTPUT.equals(type)){appendTerminal(text);}
  else if(RuntimeService.EVENT_STATE.equals(type)){onSessionState(text);}
  else if(RuntimeService.EVENT_PROOT.equals(type)){terminalStatus.setText(text==null?"":text);}
  else if(RuntimeService.EVENT_ERROR.equals(type)){appendTerminal("\n"+text+"\n");terminalStatus.setText(text==null?"Error":text.split("\n")[0]);}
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
  openKali=new Button(this);openKali.setText("Abrir Kali");openKali.setEnabled(false);root.addView(openKali);openKali.setOnClickListener(v->startRuntimeSession());
  desktop=new Button(this);desktop.setText("Escritorio Kali (VNC)");desktop.setEnabled(false);root.addView(desktop);desktop.setOnClickListener(v->startDesktop());
  tools=new Button(this);tools.setText("Conjuntos de herramientas Kali");tools.setEnabled(false);root.addView(tools);tools.setOnClickListener(v->chooseToolProfile());
  dragonLoader=new ImageView(this);
  dragonLoader.setImageResource(R.drawable.kali_dragon_loader);
  dragonLoader.setVisibility(View.GONE);
  LinearLayout.LayoutParams dragonParams=new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,LinearLayout.LayoutParams.WRAP_CONTENT);
  dragonParams.gravity=android.view.Gravity.CENTER_HORIZONTAL;dragonParams.topMargin=24;dragonParams.bottomMargin=8;
  dragonLoader.setLayoutParams(dragonParams);root.addView(dragonLoader);
  progressText=new TextView(this);root.addView(progressText);
  copyError=new Button(this);copyError.setText("Copiar error completo");copyError.setVisibility(View.GONE);root.addView(copyError);
  copyError.setOnClickListener(v->{android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);cm.setPrimaryClip(ClipData.newPlainText("OpenDeck installation error",progressText.getText()));Toast.makeText(this,"Error copiado",Toast.LENGTH_SHORT).show();});
  root.addView(buildTerminalPanel());
  setContentView(root);
  try{new InstallRecovery().recover(new RootfsLayout(getFilesDir().toPath()));}catch(Exception e){status.setText("Recovery error: "+safe(e));}
  refreshStatus();
  restoreLastProgress();
 }
 private View buildTerminalPanel(){
  terminalPanel=new LinearLayout(this);terminalPanel.setOrientation(LinearLayout.VERTICAL);
  terminalPanel.setPadding(0,24,0,0);terminalPanel.setVisibility(View.GONE);
  LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.HORIZONTAL);header.setGravity(Gravity.CENTER_VERTICAL);
  terminalStatus=new TextView(this);terminalStatus.setText("Kali session");terminalStatus.setTextColor(0xFF8BC34A);terminalStatus.setPadding(0,0,16,0);
  LinearLayout.LayoutParams zero=new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f);
  header.addView(terminalStatus,zero);
  stopSession=new Button(this);stopSession.setText("Detener");stopSession.setOnClickListener(v->{startService(new Intent(this,RuntimeService.class).setAction(RuntimeService.ACTION_STOP));terminalStatus.setText("Stopping…");terminalInput.setEnabled(false);});
  header.addView(stopSession);
  terminalPanel.addView(header);
  terminalScroll=new ScrollView(this);
  terminalView=new TextView(this);terminalView.setTypeface(Typeface.MONOSPACE);terminalView.setTextSize(12f);
  terminalView.setTextColor(0xFFC8E6C9);terminalView.setBackgroundColor(Color.BLACK);terminalView.setPadding(24,24,24,24);
  terminalView.setText("OpenDeck terminal listo.\n");
  terminalScroll.addView(terminalView);
  LinearLayout.LayoutParams scrollParams=new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,0,1f);
  terminalPanel.addView(terminalScroll,scrollParams);
  LinearLayout inputRow=new LinearLayout(this);inputRow.setOrientation(LinearLayout.HORIZONTAL);
  terminalInput=new EditText(this);terminalInput.setHint("command");terminalInput.setInputType(InputType.TYPE_CLASS_TEXT);
  terminalInput.setEnabled(false);
  LinearLayout.LayoutParams inputParams=new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f);
  inputRow.addView(terminalInput,inputParams);
  send=new Button(this);send.setText("Enviar");send.setEnabled(false);
  send.setOnClickListener(v->{String line=terminalInput.getText().toString();terminalInput.setText("");if(!line.isEmpty())sendTerminal(line);});
  inputRow.addView(send);
  terminalPanel.addView(inputRow);
  return terminalPanel;
 }
 private void startRuntimeSession(){
  terminalPanel.setVisibility(View.VISIBLE);terminalStatus.setText("Starting Kali…");
  appendTerminal("\n[OpenDeck] starting Kali session…\n");
  Intent service=new Intent(this,RuntimeService.class).setAction(RuntimeService.ACTION_START);
  if(Build.VERSION.SDK_INT>=26)startForegroundService(service);else startService(service);
 }
 private void startDesktop(){
  startActivity(new Intent(this,DesktopActivity.class).putExtra(DesktopActivity.EXTRA_PORT,5901));
 }
 private void chooseToolProfile(){
  final String[] profiles={"headless · lo esencial por consola","top10 · herramientas más usadas","default · distribución estándar","everything · suite completa (muy grande)"};
  new AlertDialog.Builder(this).setTitle("Conjunto de herramientas Kali")
   .setItems(profiles,(d,which)->installToolProfile(new String[]{"headless","top10","default","everything"}[which]))
   .setNegativeButton("Cancelar",null).show();
 }
 private void installToolProfile(String profile){
  tools.setEnabled(false);tools.setText("Instalando "+profile+"…");
  progressText.setText("Installing kali-linux-"+profile+" in the Kali session (apt, needs network, can take long)…");
  new Thread(()->{
   try{
    GuestExecutor.Result r=GuestExecutor.execute(getFilesDir().toPath(),"bash /opendeck/"+ShellLibrary.PROFILES+" "+profile,
     45L*60*1000,line->runOnUiThread(()->progressText.setText(line)));
    runOnUiThread(()->{tools.setEnabled(true);tools.setText("Conjuntos de herramientas Kali");
     progressText.setText((r.ok()?"Perfil instalado ("+profile+"): ":"Fallo ("+r.exitCode+"): ")+lastOf(r.output));
     appendTerminal("\n[OpenDeck] profile "+profile+" exit="+r.exitCode+"\n");terminalPanel.setVisibility(View.VISIBLE);});
   }catch(Exception e){runOnUiThread(()->{tools.setEnabled(true);tools.setText("Conjuntos de herramientas Kali");progressText.setText("Profile install failed: "+safe(e));});}
  },"OpenDeck-profile").start();
 }
 private static String lastOf(String output){if(output==null)return "";String[] l=output.trim().split("\n");return l.length>0?l[l.length-1]:"";}
 private void sendTerminal(String line){
  Intent service=new Intent(this,RuntimeService.class).setAction(RuntimeService.ACTION_INPUT).putExtra(RuntimeService.EXTRA_TEXT,line+"\n");
  startService(service);
 }
 private void attachToRuntimeSession(){
  Intent service=new Intent(this,RuntimeService.class).setAction(RuntimeService.ACTION_ATTACH);
  startService(service);
 }
 private void onSessionState(String state){
  terminalStatus.setText(state==null?"":state);
  boolean running="RUNNING".equals(state);
  terminalInput.setEnabled(running);send.setEnabled(running);
  if("STOPPED".equals(state)||"FAILED".equals(state)){appendTerminal("\n[OpenDeck] session "+state+"\n");openKali.setEnabled(true);}
 }
 private void appendTerminal(String text){
  if(text==null||text.isEmpty())return;
  terminalView.append(sanitize(text));
  terminalScroll.post(()->terminalScroll.fullScroll(View.FOCUS_DOWN));
 }
 /** Strips ANSI escape sequences and normalizes carriage returns for the plain-text view. */
 private static final Pattern CSI=Pattern.compile("\u001B\\[[0-9;?<=>]*[ -/]*[@-~]");
 private static final Pattern OSC=Pattern.compile("\u001B\\][^\u001B\u0007]*(\u001B\\\\|\u0007)");
 private static final Pattern ESCAPE=Pattern.compile("\u001B[@-_]");
 private static String sanitize(String text){
  String out=OSC.matcher(text).replaceAll("");
  out=CSI.matcher(out).replaceAll("");
  out=ESCAPE.matcher(out).replaceAll("");
  out=out.replace("\r\n","\n").replace('\r','\n');
  return out;
 }
 private void restoreLastProgress(){
  android.content.SharedPreferences p=getSharedPreferences("opendeck_installer",MODE_PRIVATE);
  String state=p.getString("last_state",null);if(state==null)return;
  long done=p.getLong("last_done",0),total=p.getLong("last_total",0),speed=p.getLong("last_speed",0);
  int peers=p.getInt("last_peers",0),seeds=p.getInt("last_seeds",0);
  String detail=p.getString("last_detail","");
  progressText.setText(formatProgress(state,detail,done,total,speed,peers,seeds));
  showDragonLoader(state);
  copyError.setVisibility("FAILED".equals(state)?View.VISIBLE:View.GONE);
  if("FAILED".equals(state)||"READY".equals(state)||"CANCELLED".equals(state)){
   install.setEnabled(true);install.setText("FAILED".equals(state)?"Reintentar descarga":"Instalar Kali");cancel.setEnabled(false);
  }else if("DOWNLOADING".equals(state)||"PREFLIGHT".equals(state)||"VERIFYING".equals(state)||"EXTRACTING".equals(state)){
   install.setEnabled(false);cancel.setEnabled(true);
  }
 }
 private static String formatProgress(String state,String detail,long done,long total,long speed,int peers,int seeds){
  StringBuilder b=new StringBuilder();
  b.append(stateLabel(state));
  // A known total shows percent+MB; without one (extraction) only the detail line
  // advances. READY emits (1,1): total>1 keeps the numeric block off it.
  if(total>1)b.append(" · ").append(String.format(java.util.Locale.ROOT,"%.1f%% · %.0f MB / %.0f MB",Math.min(100d,done*100d/total),done/1000000d,total/1000000d));
  // Speed/peers/seeds only make sense while downloading; other phases showed misleading zeros.
  if("DOWNLOADING".equals(state))b.append(" · ").append(String.format(java.util.Locale.ROOT,"%.2f MB/s",speed/1000000d))
   .append(" · Peers: ").append(peers).append(" · Seeds: ").append(seeds);
  if(detail!=null&&!detail.isEmpty())b.append("\n").append(detail);
  return b.toString();
 }
 private static String stateLabel(String state){
  if(state==null)return "";
  switch(state){
   case "PREFLIGHT":return "Preparando";
   case "DOWNLOADING":return "Descargando";
   case "VERIFYING":return "Verificando";
   case "EXTRACTING":return "Extrayendo";
   case "VALIDATING":return "Validando";
   case "ACTIVATING":return "Activando";
   case "READY":return "Listo";
   case "FAILED":return "Falló";
   case "CANCELLED":return "Cancelado";
   default:return state;
  }
 }
 /** Shows the animated dragon while the install runs; the numeric counter (progressText) keeps updating. */
 private void showDragonLoader(String state){
  boolean active=state!=null&&!("READY".equals(state)||"FAILED".equals(state)||"CANCELLED".equals(state));
  dragonLoader.setVisibility(active?View.VISIBLE:View.GONE);
  android.graphics.drawable.Drawable d=dragonLoader.getDrawable();
  if(d instanceof android.graphics.drawable.Animatable){
   if(active)((android.graphics.drawable.Animatable)d).start();
   else ((android.graphics.drawable.Animatable)d).stop();
  }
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
  install.setEnabled(false);selectedInstall.setEnabled(false);cancel.setEnabled(true);showDragonLoader("PREFLIGHT");progressText.setText("Starting foreground installation service…");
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
 @Override protected void onResume(){super.onResume();
  IntentFilter f=new IntentFilter(InstallService.ACTION_PROGRESS);if(Build.VERSION.SDK_INT>=33)registerReceiver(updates,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(updates,f);receiverRegistered=true;
  IntentFilter r=new IntentFilter(RuntimeService.ACTION_EVENT);if(Build.VERSION.SDK_INT>=33)registerReceiver(runtimeEvents,r,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(runtimeEvents,r);runtimeRegistered=true;
  restoreLastProgress();refreshStatus();attachToRuntimeSession();
  String pending=getSharedPreferences("opendeck_installer",MODE_PRIVATE).getString("pending_iso_delete",null);if(pending!=null)offerIsoDeletion(pending);
 }
 @Override protected void onPause(){if(receiverRegistered){unregisterReceiver(updates);receiverRegistered=false;}if(runtimeRegistered){unregisterReceiver(runtimeEvents);runtimeRegistered=false;}super.onPause();}
 private void clearPendingIsoOffer(){getSharedPreferences("opendeck_installer",MODE_PRIVATE).edit().remove("pending_iso_delete").apply();}
 private void refreshStatus(){
  File rootfs=new File(getFilesDir(),"kali/rootfs");
  boolean installed=rootfs.isDirectory();
  status.setText(installed?"Kali rootfs exists. Runtime readiness is separate.":"Kali rootfs is not installed.");
  if(openKali!=null)openKali.setEnabled(installed);
  if(desktop!=null)desktop.setEnabled(installed);
  if(tools!=null)tools.setEnabled(installed);
 }
 private static String humanRate(long bytes){if(bytes>=1024L*1024)return String.format(java.util.Locale.ROOT,"%.1f MiB/s",bytes/1048576d);return String.format(java.util.Locale.ROOT,"%.0f KiB/s",bytes/1024d);}
 private static String safe(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
}
