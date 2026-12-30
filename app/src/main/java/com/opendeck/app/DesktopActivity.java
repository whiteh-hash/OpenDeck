package com.opendeck.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Graphical Kali desktop session: guest X/VNC streamed into a view, plus the audio bridge. */
public final class DesktopActivity extends Activity {
    public static final String EXTRA_PORT = "vnc_port", EXTRA_GEOMETRY = "vnc_geometry";
    private static final int DEFAULT_VNC_PORT = 5901, DEFAULT_AUDIO_PORT = 4790;
    private static final Pattern READY = Pattern.compile("VNC_READY\\s+(\\d+)\\s+(\\S+)");

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status, logText;
    private ScrollView logScroll;
    private EditText commandLine;
    private VncView vncView;
    private VncClient vnc;
    private AudioBridgeServer audioServer;
    private AudioTrackSink audioSink;
    private AtomicReference<Thread> worker = new AtomicReference<>();
    private volatile int vncPort = DEFAULT_VNC_PORT;
    private volatile boolean destroyed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        vncPort = getIntent().getIntExtra(EXTRA_PORT, DEFAULT_VNC_PORT);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this); bar.setOrientation(LinearLayout.HORIZONTAL); bar.setGravity(Gravity.CENTER_VERTICAL);
        status = new TextView(this); status.setText("Kali desktop · VNC " + vncPort);
        LinearLayout.LayoutParams zero = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bar.addView(status, zero);
        Button connect = new Button(this); connect.setText("Conectar"); connect.setOnClickListener(v -> startDesktop());
        Button stop = new Button(this); stop.setText("Cerrar"); stop.setOnClickListener(v -> closeEverything());
        Button keyboard = new Button(this); keyboard.setText("Teclado"); keyboard.setOnClickListener(v -> toggleKeyboard());
        Button clipOut = new Button(this); clipOut.setText("Portapapeles→Kali"); clipOut.setOnClickListener(v -> sendClipboardToGuest());
        Button audio = new Button(this); audio.setText("Audio"); audio.setOnClickListener(v -> toggleAudio());
        bar.addView(connect); bar.addView(audio); bar.addView(keyboard); bar.addView(clipOut); bar.addView(stop);
        root.addView(bar);

        vncView = new VncView(this);
        LinearLayout.LayoutParams viewParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(vncView, viewParams);

        commandLine = new EditText(this); commandLine.setHint("teclado → escritorio Kali");
        commandLine.setVisibility(View.GONE); commandLine.setSingleLine();
        commandLine.setImeOptions(EditorInfo.IME_ACTION_NONE);
        attachKeyListener(commandLine);
        root.addView(commandLine);

        logScroll = new ScrollView(this);
        logText = new TextView(this); logText.setTextSize(10f); logText.setPadding(12, 8, 12, 8);
        logScroll.addView(logText); logScroll.setVisibility(View.GONE);
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 220);
        root.addView(logScroll, logParams);
        setContentView(root);
    }

    private void attachKeyListener(EditText input) {
        input.setOnKeyListener((v, keyCode, event) -> {
            int keysym = VncView.keysymForKeyCode(keyCode);
            if (keysym > 0 && vnc != null && event.getAction() == KeyEvent.ACTION_DOWN) {
                try { vnc.sendKey(keysym, true); vnc.sendKey(keysym, false); return true; } catch (IOException ignored) {}
            }
            return false;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (vnc == null || s.length() == 0) return;
                char ch = s.charAt(s.length() - 1);
                int keysym = VncView.keysym(ch);
                if (keysym > 0) {
                    try { vnc.sendKey(keysym, true); vnc.sendKey(keysym, false); } catch (IOException ignored) {}
                }
                s.delete(0, s.length());
            }
        });
    }

    private void startDesktop() {
        if (busy()) return;
        logScroll.setVisibility(View.VISIBLE);
        appendLog("[opendeck] preparing guest desktop (first run installs tigervnc + openbox)...\n");
        Thread task = new Thread(() -> {
            try {
                GuestExecutor.Result ready = GuestExecutor.execute(getFilesDir().toPath(), "bash /opendeck/" + ShellLibrary.DESKTOP + " " + vncPort,
                        20L * 60 * 1000, line -> main.post(() -> appendLog(line + "\n")));
                if (!ready.ok()) {
                    postStatus("guest desktop failed: " + firstLines(ready.output));
                    return;
                }
                Matcher m = READY.matcher(ready.output);
                if (m.find()) vncPort = Integer.parseInt(m.group(1));
                postStatus("conectando VNC 127.0.0.1:" + vncPort + "...");
                connectVnc(vncPort);
            } catch (Exception e) {
                postStatus("desktop error: " + safe(e));
            }
        }, "OpenDeck-desktop");
        worker.set(task); task.start();
    }

    private void connectVnc(int port) {
        try {
            vnc = new VncClient("127.0.0.1", port, new VncClient.Listener() {
                @Override public void onConnected(int w, int h, String name) {
                    postStatus("conectado: " + w + "x" + h + " " + name);
                }
                @Override public void onFramebuffer(int[] px, int w, int h) { vncView.updateFramebuffer(px, w, h); }
                @Override public void onResize(int w, int h) { postStatus("escritorio: " + w + "x" + h); }
                @Override public void onClipboard(String text) {
                    final String t = text == null ? "" : text;
                    main.post(() -> {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) { cm.setPrimaryClip(ClipData.newPlainText("OpenDeck Kali", t)); Toast.makeText(getApplicationContext(), "Portapapeles Kali copiado", Toast.LENGTH_SHORT).show(); }
                    });
                }
                @Override public void onBell() { main.post(() -> Toast.makeText(getApplicationContext(), "Bell", Toast.LENGTH_SHORT).show()); }
                @Override public void onDisconnected(String reason) {
                    postStatus("desconectado: " + reason);
                    if (!destroyed) runOnUiThread(() -> { if (vnc != null) { vnc.close(); vnc = null; } });
                }
            });
            vncView.attach(vnc);
        } catch (IOException e) {
            postStatus("VNC connection failed: " + safe(e) + " (ejecuta Conectar de nuevo si el servidor tardó)");
        }
    }

    private void toggleAudio() {
        if (audioServer != null && audioServer.isRunning()) {
            audioServer.close();
            if (audioSink != null) audioSink.release();
            audioServer = null; audioSink = null;
            postStatus("audio bridge detenido");
            return;
        }
        if (busy()) return;
        audioSink = new AudioTrackSink();
        audioServer = new AudioBridgeServer(DEFAULT_AUDIO_PORT, audioSink);
        try { audioServer.start(); } catch (IOException e) { postStatus("audio server: " + safe(e)); return; }
        Thread task = new Thread(() -> {
            try {
                GuestExecutor.Result r = GuestExecutor.execute(getFilesDir().toPath(), "bash /opendeck/" + ShellLibrary.AUDIO + " " + DEFAULT_AUDIO_PORT,
                        10L * 60 * 1000, line -> main.post(() -> appendLog("[audio] " + line + "\n")));
                if (!r.ok()) postStatus("guest audio failed: " + firstLines(r.output));
            } catch (Exception e) { postStatus("audio error: " + safe(e)); }
        }, "OpenDeck-audio");
        worker.set(task); task.start();
        postStatus("audio bridge activo en :" + DEFAULT_AUDIO_PORT + " (pulseaudio → Android)");
    }

    private void toggleKeyboard() {
        commandLine.setVisibility(commandLine.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        if (commandLine.getVisibility() == View.VISIBLE) {
            commandLine.requestFocus();
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(commandLine, 0);
        }
    }

    private void sendClipboardToGuest() {
        if (vnc == null) { Toast.makeText(this, "no hay sesión VNC activa", Toast.LENGTH_SHORT).show(); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null) return;
        CharSequence text = cm.getPrimaryClip().getItemAt(0).getText();
        if (text == null) return;
        new Thread(() -> {
            try { vnc.sendCutText(text.toString()); }
            catch (IOException e) { postStatus("clipboard: " + safe(e)); }
        }).start();
    }

    private void closeEverything() {
        destroyed = true;
        if (vnc != null) { vnc.close(); vnc = null; }
        if (audioServer != null) audioServer.close();
        if (audioSink != null) audioSink.release();
        Thread task = worker.get();
        if (task != null) task.interrupt();
        new Thread(() -> {
            try { GuestExecutor.execute(getFilesDir().toPath(), "vncserver -kill :" + (vncPort - 5900), 15000, null); }
            catch (Exception ignored) {}
        }, "OpenDeck-vnckill").start();
        finish();
    }

    private boolean busy() {
        Thread task = worker.get();
        return task != null && task.isAlive();
    }

    private void postStatus(String text) { main.post(() -> { status.setText(text); appendLog("[status] " + text + "\n"); }); }

    private synchronized void appendLog(String line) {
        CharSequence existing = logText.getText();
        String next = (existing.length() > 8000 ? existing.subSequence(existing.length() - 8000, existing.length()) : existing) + line;
        logText.setText(next);
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private static String firstLines(String output) {
        if (output == null) return "";
        String[] lines = output.trim().split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, lines.length - 4); i < lines.length; i++) b.append(lines[i].trim()).append(" | ");
        return b.length() > 300 ? b.substring(0, 300) : b.toString();
    }

    private static String safe(Throwable t) { return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage(); }

    /** Feeds guest PCM (s16le 44.1k stereo) into the Android audio stack. */
    private final class AudioTrackSink implements AudioBridgeServer.Sink {
        private AudioTrack track;
        @Override public void onStreamStarted() {
            int minBuffer = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack(AudioManager.STREAM_MUSIC, 44100, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuffer, 8192), AudioTrack.MODE_STREAM);
            track.play();
        }
        @Override public void onPcm(byte[] chunk, int length) {
            AudioTrack t = track;
            if (t != null && t.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) t.write(chunk, 0, length);
        }
        @Override public void onStreamEnded(String reason) {
            postStatus("audio: " + reason);
            release();
        }
        void release() {
            AudioTrack t = track; track = null;
            if (t != null) { try { t.stop(); t.release(); } catch (IllegalStateException ignored) {} }
        }
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (vnc != null) vnc.close();
        if (audioServer != null) audioServer.close();
        if (audioSink != null) audioSink.release();
        super.onDestroy();
    }
}
