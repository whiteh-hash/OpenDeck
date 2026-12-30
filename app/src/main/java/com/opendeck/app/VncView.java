package com.opendeck.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** Renders the VNC framebuffer and maps touch events into VNC input. */
public final class VncView extends View {
    private static final int BTN_LEFT = 1, BTN_RIGHT = 4;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint();
    private volatile VncClient client;
    private volatile Bitmap bitmap;
    private float scale = 1, offsetX = 0, offsetY = 0;
    private float lastX, lastY;
    private boolean dragging, longPressFired;
    private Runnable longPress;
    private int longPressTimeout = ViewConfiguration.getLongPressTimeout();

    public VncView(Context context) {
        super(context);
        paint.setFilterBitmap(true);
    }

    public void attach(VncClient vncClient) {
        client = vncClient;
    }

    /** Called (marshaled to the UI thread) with each framebuffer update. */
    public void updateFramebuffer(final int[] pixels, final int w, final int h) {
        main.post(() -> {
            if (bitmap == null || bitmap.getWidth() != w || bitmap.getHeight() != h) {
                bitmap = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
            }
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
            invalidate();
        });
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) return;
        computeScale();
        canvas.drawBitmap(bitmap, null, new RectF(offsetX, offsetY, offsetX + bitmap.getWidth() * scale, offsetY + bitmap.getHeight() * scale), paint);
    }

    private void computeScale() {
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0 || bitmap == null) return;
        scale = Math.min(vw / (float) bitmap.getWidth(), vh / (float) bitmap.getHeight());
        offsetX = (vw - bitmap.getWidth() * scale) / 2f;
        offsetY = (vh - bitmap.getHeight() * scale) / 2f;
    }

    private int toFramebufferX(float x) { computeScale(); return Math.round((x - offsetX) / scale); }
    private int toFramebufferY(float y) { computeScale(); return Math.round((y - offsetY) / scale); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        VncClient vnc = client;
        if (vnc == null) return false;
        float slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX(); lastY = event.getY();
                dragging = false; longPressFired = false;
                longPress = () -> {
                    if (!dragging) {
                        longPressFired = true;
                        try {
                            vnc.sendPointer(BTN_RIGHT, toFramebufferX(lastX), toFramebufferY(lastY));
                            vnc.sendPointer(0, toFramebufferX(lastX), toFramebufferY(lastY));
                        } catch (Exception ignored) {}
                    }
                };
                main.postDelayed(longPress, longPressTimeout * 2);
                return true;
            case MotionEvent.ACTION_MOVE:
                float x = event.getX(), y = event.getY();
                if (!dragging && (Math.abs(x - lastX) > slop || Math.abs(y - lastY) > slop)) {
                    dragging = true;
                    if (longPress != null) main.removeCallbacks(longPress);
                }
                if (dragging) {
                    try { vnc.sendPointer(BTN_LEFT, toFramebufferX(x), toFramebufferY(y)); } catch (Exception ignored) {}
                }
                lastX = x; lastY = y;
                return true;
            case MotionEvent.ACTION_UP:
                if (longPress != null) main.removeCallbacks(longPress);
                if (dragging) {
                    try { vnc.sendPointer(0, toFramebufferX(event.getX()), toFramebufferY(event.getY())); } catch (Exception ignored) {}
                    return true;
                }
                if (!longPressFired) { // quick tap == left click
                    int fx = toFramebufferX(event.getX()), fy = toFramebufferY(event.getY());
                    try { vnc.sendPointer(BTN_LEFT, fx, fy); vnc.sendPointer(0, fx, fy); } catch (Exception ignored) {}
                }
                return true;
            default:
                return false;
        }
    }

    /** Maps an Android key code / unicode char into an X11 keysym. */
    public static int keysym(int unicode) {
        if (unicode >= 0x20 && unicode <= 0x7e) return unicode; // ASCII printable: identical keysym
        switch (unicode) {
            case '\n': case '\r': return 0xFF0D; // Return
            case '\t': return 0xFF09;            // Tab
            case 0x7f: return 0xFFFF;            // Delete
            default: return unicode >= 0x80 ? unicode : -1;
        }
    }

    public static int keysymForKeyCode(int keyCode) {
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_ENTER: return 0xFF0D;
            case android.view.KeyEvent.KEYCODE_DEL: return 0xFF08; // BackSpace
            case android.view.KeyEvent.KEYCODE_TAB: return 0xFF09;
            case android.view.KeyEvent.KEYCODE_ESCAPE: return 0xFF1B;
            case android.view.KeyEvent.KEYCODE_DPAD_UP: return 0xFF52;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN: return 0xFF54;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT: return 0xFF51;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT: return 0xFF53;
            case android.view.KeyEvent.KEYCODE_SHIFT_LEFT: case android.view.KeyEvent.KEYCODE_SHIFT_RIGHT: return 0xFFE1;
            case android.view.KeyEvent.KEYCODE_CTRL_LEFT: case android.view.KeyEvent.KEYCODE_CTRL_RIGHT: return 0xFFE3;
            case android.view.KeyEvent.KEYCODE_ALT_LEFT: case android.view.KeyEvent.KEYCODE_ALT_RIGHT: return 0xFFE9;
            case android.view.KeyEvent.KEYCODE_F1: return 0xFFBE; case android.view.KeyEvent.KEYCODE_F2: return 0xFFBF;
            case android.view.KeyEvent.KEYCODE_F3: return 0xFFC0; case android.view.KeyEvent.KEYCODE_F4: return 0xFFC1;
            case android.view.KeyEvent.KEYCODE_HOME: return 0xFF50;
            case android.view.KeyEvent.KEYCODE_MOVE_END: return 0xFF57;
            case android.view.KeyEvent.KEYCODE_PAGE_UP: return 0xFF55;
            case android.view.KeyEvent.KEYCODE_PAGE_DOWN: return 0xFF56;
            default: return -1;
        }
    }
}
