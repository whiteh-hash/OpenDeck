package com.opendeck.app;

import org.junit.Test;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class AudioBridgeTest {

    @Test public void streamsPcmFromOneConnectionToSink() throws Exception {
        List<byte[]> received = new CopyOnWriteArrayList<>();
        ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<>();
        CountDownLatch started = new CountDownLatch(1), ended = new CountDownLatch(1);
        // bind an ephemeral AudioBridgeServer
        java.util.concurrent.atomic.AtomicInteger port = new java.util.concurrent.atomic.AtomicInteger(0);
        ServerSocket probe = new ServerSocket(0);
        port.set(probe.getLocalPort());
        probe.close();
        AudioBridgeServer server = new AudioBridgeServer(port.get(), new AudioBridgeServer.Sink() {
            @Override public void onStreamStarted() { events.add("started"); started.countDown(); }
            @Override public void onPcm(byte[] chunk, int length) { received.add(java.util.Arrays.copyOf(chunk, length)); }
            @Override public void onStreamEnded(String reason) { events.add("ended:" + reason); ended.countDown(); }
        });
        server.start();
        assertTrue(server.isRunning());

        byte[] pcm = new byte[]{0x01, 0x02, 0x03, 0x04};
        Thread client = new Thread(() -> {
            try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port.get());
                 OutputStream out = socket.getOutputStream()) {
                started.await(5, TimeUnit.SECONDS);
                out.write(pcm); out.flush();
                socket.shutdownOutput(); // stream ends -> sink gets onStreamEnded
                ended.await(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {}
        });
        client.setDaemon(true); client.start();

        assertTrue("stream must start", started.await(5, TimeUnit.SECONDS));
        assertTrue("end must be reported", ended.await(5, TimeUnit.SECONDS));
        assertEquals(1, received.size());
        assertArrayEquals(pcm, received.get(0));
        assertTrue(events.peek().startsWith("started"));
        server.close();
        assertFalse(server.isRunning());
    }

    @Test public void closeIsIdempotentAndToleratesEarlyClose() {
        AudioBridgeServer server = new AudioBridgeServer(14790, new AudioBridgeServer.Sink() {
            @Override public void onStreamStarted() {}
            @Override public void onPcm(byte[] c, int l) {}
            @Override public void onStreamEnded(String r) {}
        });
        server.close();
        server.close(); // second close must not throw
    }

    @Test public void rejectsInvalidPort() {
        try { new AudioBridgeServer(0, null); fail("port 0 must be rejected"); }
        catch (IllegalArgumentException expected) {}
        try { new AudioBridgeServer(70000, null); fail("port > 65535 must be rejected"); }
        catch (IllegalArgumentException expected) {}
    }
}
