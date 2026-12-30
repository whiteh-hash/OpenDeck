package com.opendeck.app;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Audio bridge server: listens on localhost, accepts a single PCM stream
 * (s16le 44100 Hz stereo from the guest's parec) and pushes the samples to a
 * sink. Pure Java so the socket/stream logic is unit-testable in the JVM.
 */
public final class AudioBridgeServer implements Closeable {
    public interface Sink {
        void onStreamStarted();
        void onPcm(byte[] chunk, int length);
        void onStreamEnded(String reason);
    }

    private final int port;
    private final Sink sink;
    private volatile boolean running;
    private volatile ServerSocket serverSocket;
    private volatile Socket active;
    private volatile Thread acceptThread, pumpThread;

    public AudioBridgeServer(int port, Sink sink) {
        if (port <= 0 || port > 65535) throw new IllegalArgumentException("invalid port");
        this.port = port;
        this.sink = sink;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        running = true;
        serverSocket = new ServerSocket(port, 1, java.net.InetAddress.getLoopbackAddress());
        acceptThread = new Thread(this::acceptLoop, "OpenDeck-audio-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void acceptLoop() {
        while (running) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException e) {
                if (running) sink.onStreamEnded("audio server stopped: " + safe(e));
                return;
            }
            Socket previous;
            synchronized (this) { previous = active; active = socket; }
            if (previous != null) closeQuietly(previous);
            pumpThread = new Thread(() -> pump(socket), "OpenDeck-audio-pump");
            pumpThread.setDaemon(true);
            pumpThread.start();
        }
    }

    private void pump(Socket socket) {
        sink.onStreamStarted();
        try {
            InputStream in = socket.getInputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) > 0) sink.onPcm(chunk, n);
            sink.onStreamEnded("stream closed by guest");
        } catch (IOException e) {
            sink.onStreamEnded(safe(e));
        } finally {
            closeQuietly(socket);
            if (active == socket) active = null;
        }
    }

    public boolean isRunning() { return running; }
    public int getPort() { return port; }

    @Override public synchronized void close() {
        running = false;
        closeQuietly(active);
        closeQuietly(serverSocket);
        if (acceptThread != null) acceptThread.interrupt();
        if (pumpThread != null) pumpThread.interrupt();
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (IOException ignored) {}
    }

    private static String safe(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
