package com.opendeck.app;
import android.app.Activity;import android.os.Bundle;import android.widget.*;import android.view.View;import java.io.File;
public final class OpenDeckActivity extends Activity {
 private TextView status;
 @Override public void onCreate(Bundle state){super.onCreate(state);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(32,48,32,32);
 TextView title=new TextView(this);title.setText("OpenDeck");title.setTextSize(28);root.addView(title);
 TextView subtitle=new TextView(this);subtitle.setText("Kali Linux ARM64 environment");root.addView(subtitle);
 status=new TextView(this);status.setPadding(0,32,0,32);root.addView(status);
 Button start=new Button(this);start.setText("Start Linux session");start.setEnabled(false);root.addView(start);
 start.setOnClickListener(v->status.setText("Interactive terminal is not enabled until PTY support is available."));
 setContentView(root);refreshStatus();
 }
 private void refreshStatus(){File rootfs=new File(getFilesDir(),"kali/rootfs");status.setText(rootfs.isDirectory()?"Rootfs detected. Runtime readiness must be validated.":"Kali rootfs not installed. Installer manifest is not configured.");}
}