package com.opendeck.app;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Minimal RFB 3.8 / 3.7 / 3.3 VNC client: connects to the VNC server the guest
 * runs on localhost, requests a 32-bit true-colour pixel format and handles
 * Raw, CopyRect and DesktopSize. Pure Java on purpose so the protocol layer
 * is unit-testable in the JVM.
 */
public final class VncClient {
    public interface Listener {
        void onConnected(int width, int height, String name);
        void onFramebuffer(int[] pixels, int width, int height);
        void onResize(int width, int height);
        void onClipboard(String text);
        void onBell();
        void onDisconnected(String reason);
    }

    public static final int ENC_RAW = 0, ENC_COPY_RECT = 1, ENC_DESKTOP_SIZE = -223;
    private static final int[] ENCodings = {ENC_RAW, ENC_COPY_RECT, ENC_DESKTOP_SIZE};

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final Listener listener;
    private final Thread reader;
    private volatile boolean open = true;
    private volatile int width, height;
    private volatile int[] pixels;

    public VncClient(String host, int port, Listener listener) throws IOException {
        this.listener = listener;
        socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 10000);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(120000);
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) {}
            throw e;
        }
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 64 * 1024));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 4096));
        handshake();
        reader = new Thread(this::readLoop, "OpenDeck-vnc");
        reader.setDaemon(true);
        reader.start();
    }

    private void handshake() throws IOException {
        byte[] banner = new byte[12];
        in.readFully(banner);
        String serverVersion = new String(banner, StandardCharsets.ISO_8859_1);
        if (!serverVersion.startsWith("RFB ") || !serverVersion.endsWith("\n")) {
            throw new IOException("Not a VNC server: " + serverVersion.trim());
        }
        // RFB versions are zero-padded three-digit fields, e.g. "RFB 003.008\n" == 3.8.
        int dot = serverVersion.indexOf('.', 4);
        if (dot < 6 || dot > 7) throw new IOException("Malformed VNC version: " + serverVersion.trim());
        int major, minor;
        try {
            major = Integer.parseInt(serverVersion.substring(4, dot).trim());
            minor = Integer.parseInt(serverVersion.substring(dot + 1, 11).trim());
        } catch (NumberFormatException e) {
            throw new IOException("Malformed VNC version: " + serverVersion.trim());
        }
        out.write(banner); // echo the server's version back
        out.flush();

        int security;
        if (major > 3 || (major == 3 && minor >= 7)) {
            int count = in.readUnsignedByte();
            if (count == 0) throw new IOException("VNC server refused: " + readReason());
            int chosen = -1;
            for (int i = 0; i < count; i++) {
                int type = in.readUnsignedByte();
                if (type == 1 && chosen < 0) chosen = 1; // None
            }
            if (chosen < 0) throw new IOException("VNC server demands authentication, OpenDeck needs SecurityTypes=None on localhost");
            out.write(chosen);
            out.flush();
            if (major > 3 || (major == 3 && minor >= 8)) {
                if (in.readInt() != 0) throw new IOException("VNC security handshake failed: " + readReason());
            }
            security = chosen;
        } else {
            security = in.readInt(); // RFB 3.3: server picks
            if (security != 1) throw new IOException("VNC server demands authentication (type " + security + ")");
        }

        out.write(1); // ClientInit: shared session
        out.flush();
        width = in.readUnsignedShort();
        height = in.readUnsignedShort();
        skipServerPixelFormat();
        int nameLength = in.readInt();
        if (nameLength < 0 || nameLength > 4096) throw new IOException("VNC server name length is invalid");
        byte[] name = new byte[nameLength];
        in.readFully(name);
        pixels = new int[width * height];

        sendSetPixelFormat();
        sendSetEncodings();
        requestUpdate(false);
        listener.onConnected(width, height, new String(name, StandardCharsets.UTF_8));
    }

    private void skipServerPixelFormat() throws IOException {
        int bpp = in.readUnsignedByte(); // bitsPerPixel
        in.readUnsignedByte(); // depth
        in.readUnsignedByte(); // big-endian flag
        in.readUnsignedByte(); // true-colour flag
        if (bpp != 8 && bpp != 16 && bpp != 32) throw new IOException("Unsupported server pixel depth: " + bpp);
        in.readShort(); in.readShort(); in.readShort(); // colour maxima
        in.readByte(); in.readByte(); in.readByte(); // colour shifts
        in.skipBytes(3);
    }

    /** Requests 32bpp true-colour little-endian RGB: value = r | g<<8 | b<<16, i.e. an ARGB int. */
    private void sendSetPixelFormat() throws IOException {
        // SetPixelFormat = type(1) + padding(3) + pixel-format(16) = exactly 20 bytes.
        // The 16-byte pixel format itself ends in 3 bytes of padding.
        out.write(0); out.write(0); out.write(0); out.write(0);
        out.writeByte(32); out.writeByte(24);
        out.writeByte(0); out.writeByte(1); // little-endian, true-colour
        out.writeShort(255); out.writeShort(255); out.writeShort(255);
        out.writeByte(0); out.writeByte(8); out.writeByte(16);
        out.write(0); out.write(0); out.write(0); // pixel-format trailing padding
        out.flush();
    }

    private void sendSetEncodings() throws IOException {
        out.write(2); out.write(0);
        out.writeShort(ENCodings.length);
        for (int encoding : ENCodings) out.writeInt(encoding);
        out.flush();
    }

    public synchronized void requestUpdate(boolean incremental) throws IOException {
        ensureOpen();
        out.write(3);
        out.write(incremental ? 1 : 0);
        out.writeShort(0); out.writeShort(0);
        out.writeShort(width); out.writeShort(height);
        out.flush();
    }

    private void readLoop() {
        String failure = null;
        try {
            while (open) {
                int type = in.readUnsignedByte();
                switch (type) {
                    case 0: readFramebufferUpdate(); break;
                    case 1: // SetColourMapEntries: pad(1) first(2) n(2) + n*6 colour bytes
                        in.skipBytes(1);
                        in.skipBytes(2);
                        int colours = in.readUnsignedShort();
                        in.skipBytes(colours * 6);
                        break;
                    case 2: listener.onBell(); break;
                    case 3: readServerCutText(); break;
                    default: throw new IOException("Unexpected VNC message type " + type);
                }
            }
        } catch (Exception e) {
            failure = safe(e);
        }
        open = false;
        listener.onDisconnected(failure == null ? "closed" : failure);
    }

    private void readFramebufferUpdate() throws IOException {
        in.skipBytes(1);
        int rectangles = in.readUnsignedShort();
        for (int i = 0; i < rectangles && open; i++) {
            int x = in.readUnsignedShort(), y = in.readUnsignedShort();
            int w = in.readUnsignedShort(), h = in.readUnsignedShort();
            int encoding = in.readInt();
            if (encoding == ENC_DESKTOP_SIZE) {
                width = w; height = h; pixels = new int[width * height];
                listener.onResize(w, h);
                requestUpdate(false);
                continue;
            }
            if (w == 0 || h == 0) continue;
            if (x + w > width || y + h > height) { // rect past the edge: drain and resync
                if (encoding == ENC_RAW) skipFully((long) w * h * 4);
                else if (encoding == ENC_COPY_RECT) skipFully(4);
                else throw new IOException("Stream desynchronized after out-of-range rect");
                requestUpdate(false);
                continue;
            }
            if (encoding == ENC_RAW) {
                byte[] data = new byte[w * h * 4];
                in.readFully(data);
                for (int p = 0, o = 0; p < w * h; p++, o += 4) {
                    pixels[(y + p / w) * width + x + p % w] =
                            0xFF000000 | (data[o] & 255) | ((data[o + 1] & 255) << 8) | ((data[o + 2] & 255) << 16);
                }
            } else if (encoding == ENC_COPY_RECT) {
                int srcX = in.readUnsignedShort(), srcY = in.readUnsignedShort();
                for (int row = 0; row < h; row++) {
                    int src = (srcY + row) * width + srcX, dst = (y + row) * width + x;
                    System.arraycopy(pixels, src, pixels, dst, w);
                }
            } else {
                // Unknown encodings carry unknown lengths: the stream cannot be resynced.
                throw new IOException("Unsupported VNC encoding " + encoding);
            }
            listener.onFramebuffer(pixels, width, height);
        }
        requestUpdate(true);
    }

    private void readServerCutText() throws IOException {
        in.skipBytes(3);
        int length = in.readInt();
        if (length <= 0 || length > 1024 * 1024) return;
        byte[] text = new byte[length];
        in.readFully(text);
        listener.onClipboard(new String(text, StandardCharsets.UTF_8));
    }

    // ---- input ----

    public synchronized void sendPointer(int buttonMask, int x, int y) throws IOException {
        ensureOpen();
        out.write(5); out.write(buttonMask);
        out.writeShort((short) Math.max(0, Math.min(65535, x)));
        out.writeShort((short) Math.max(0, Math.min(65535, y)));
        out.flush();
    }

    public synchronized void sendKey(int keysym, boolean down) throws IOException {
        ensureOpen();
        out.write(4); out.write(down ? 1 : 0); out.write(0); out.write(0);
        out.writeInt(keysym);
        out.flush();
    }

    public synchronized void sendCutText(String text) throws IOException {
        ensureOpen();
        byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        out.write(6); out.write(0); out.write(0); out.write(0);
        out.writeInt(bytes.length);
        out.write(bytes);
        out.flush();
    }

    public boolean isOpen() { return open; }
    public int framebufferWidth() { return width; }
    public int framebufferHeight() { return height; }

    public void close() {
        if (!open) return;
        open = false;
        try { socket.close(); } catch (IOException ignored) {}
        if (reader != null) reader.interrupt();
    }

    private void ensureOpen() throws IOException { if (!open) throw new IOException("VNC connection is closed"); }

    private String readReason() throws IOException {
        int length = in.readInt();
        if (length <= 0 || length > 4096) return "unknown";
        byte[] reason = new byte[length];
        in.readFully(reason);
        return new String(reason, StandardCharsets.UTF_8);
    }

    private void skipFully(long bytes) throws IOException {
        while (bytes > 0) {
            long skipped = in.skip(bytes);
            if (skipped <= 0) throw new IOException("VNC stream ended while skipping");
            bytes -= skipped;
        }
    }

    private static String safe(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
