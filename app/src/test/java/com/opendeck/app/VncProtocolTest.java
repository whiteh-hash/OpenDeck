package com.opendeck.app;

import org.junit.Test;
import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.Assert.*;

/** End-to-end protocol test: VncClient against an in-JVM fake RFB server. */
public class VncProtocolTest {

    /** Minimal RFB 3.8 server: None auth, ServerInit, Raw rect, CutText; records client input. */
    static final class FakeRfbServer {
        final ServerSocket server;
        final List<byte[]> clientMessages = new CopyOnWriteArrayList<>();
        final CountDownLatch inputs = new CountDownLatch(3);
        final int width = 4, height = 2;
        volatile String cutTextFromClient;

        FakeRfbServer() throws IOException {
            server = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        }

        int port() { return server.getLocalPort(); }

        void serve() {
            try (Socket socket = server.accept();
                 DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                 DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()))) {
                socket.setSoTimeout(15000);
                out.write("RFB 003.008\n".getBytes(StandardCharsets.ISO_8859_1)); out.flush();
                byte[] echoed = new byte[12]; in.readFully(echoed);
                out.write(1); out.write(1); out.flush(); // security types: [None]
                assertEquals(1, in.readUnsignedByte()); // client picked None
                out.writeInt(0); out.flush(); // security result OK
                in.readUnsignedByte(); // ClientInit shared
                // ServerInit: 4x2, 32bpp server format, name "tst"
                out.writeShort(width); out.writeShort(height);
                out.write(32); out.write(24); out.write(0); out.write(1);
                out.writeShort(255); out.writeShort(255); out.writeShort(255);
                out.write(0); out.write(8); out.write(16);
                out.write(0); out.write(0); out.write(0);
                out.writeInt(3); out.write("tst".getBytes(StandardCharsets.US_ASCII)); out.flush();
                expectSetupMessage(in);
                expectSetupMessage(in);
                expectSetupMessage(in);
                sendRawRect(out);
                sendCutText(out);
                dispatchClientInput(in);
            } catch (IOException ignored) {
                // timeouts / abrupt close: the latch simply stays short
            } finally {
                try { server.close(); } catch (IOException ignored) {}
            }
        }

        /** Handles SetPixelFormat (20), SetEncodings, FramebufferUpdateRequest (10). */
        private void expectSetupMessage(DataInputStream in) throws IOException {
            int type = in.readUnsignedByte();
            if (type == 0) in.skipBytes(19);
            else if (type == 2) { in.skipBytes(1); int n = in.readUnsignedShort(); for (int i = 0; i < n; i++) in.readInt(); }
            else if (type == 3) in.skipBytes(9);
            else throw new IOException("unexpected setup message " + type);
        }

        private void sendRawRect(DataOutputStream out) throws IOException {
            out.write(0); out.write(0); out.writeShort(1);
            out.writeShort(0); out.writeShort(0); out.writeShort(width); out.writeShort(height);
            out.writeInt(0); // Raw
            for (int i = 0; i < width * height; i++) { out.write(0x11); out.write(0x22); out.write(0x33); out.write(0); }
            out.flush();
        }

        private void sendCutText(DataOutputStream out) throws IOException {
            byte[] text = "clip".getBytes(StandardCharsets.UTF_8);
            out.write(3); out.write(0); out.write(0); out.write(0);
            out.writeInt(text.length); out.write(text); out.flush();
        }

        /** Dispatches client messages: skips update requests, records pointer/key/cuttext. */
        private void dispatchClientInput(DataInputStream in) throws IOException {
            while (inputs.getCount() > 0) {
                int type = in.readUnsignedByte();
                switch (type) {
                    case 3: in.skipBytes(9); continue; // FramebufferUpdateRequest after the Raw rect
                    case 5: { // PointerEvent: mask + x + y
                        byte[] message = new byte[6];
                        message[0] = 5;
                        in.readFully(message, 1, 5);
                        clientMessages.add(message);
                        inputs.countDown();
                        continue;
                    }
                    case 4: { // KeyEvent: down + pad2 + keysym4
                        byte[] message = new byte[8];
                        message[0] = 4;
                        in.readFully(message, 1, 7);
                        clientMessages.add(message);
                        inputs.countDown();
                        continue;
                    }
                    case 6: { // ClientCutText: pad3 + len + text
                        in.skipBytes(3);
                        int len = in.readInt();
                        byte[] text = new byte[len];
                        in.readFully(text);
                        cutTextFromClient = new String(text, StandardCharsets.UTF_8);
                        clientMessages.add(new byte[]{6});
                        inputs.countDown();
                        continue;
                    }
                    default: throw new IOException("unexpected client message " + type);
                }
            }
        }
    }

    @Test public void handshakeFramebufferClipboardAndInputRoundTrip() throws Exception {
        FakeRfbServer fake = new FakeRfbServer();
        Thread serverThread = new Thread(fake::serve, "fake-rfb");
        serverThread.setDaemon(true); serverThread.start();

        ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<>();
        java.util.concurrent.atomic.AtomicReference<int[]> pixels = new java.util.concurrent.atomic.AtomicReference<>();
        final CountDownLatch connected = new CountDownLatch(1), fb = new CountDownLatch(1), clip = new CountDownLatch(1);
        final int[] dims = new int[2];

        VncClient client = new VncClient("127.0.0.1", fake.port(), new VncClient.Listener() {
            @Override public void onConnected(int w, int h, String name) { dims[0] = w; dims[1] = h; events.add("connected:" + w + "x" + h + ":" + name); connected.countDown(); }
            @Override public void onFramebuffer(int[] px, int w, int h) { pixels.set(px); fb.countDown(); }
            @Override public void onResize(int w, int h) { events.add("resize:" + w + "x" + h); }
            @Override public void onClipboard(String text) { events.add("clipboard:" + text); clip.countDown(); }
            @Override public void onBell() { events.add("bell"); }
            @Override public void onDisconnected(String reason) { events.add("disconnected:" + reason); }
        });

        assertTrue("client must connect within 5s", connected.await(5, TimeUnit.SECONDS));
        assertTrue("framebuffer must arrive", fb.await(5, TimeUnit.SECONDS));
        assertTrue("clipboard must arrive", clip.await(5, TimeUnit.SECONDS));
        // pixel decoding: r=0x11 g=0x22 b=0x33 -> ARGB 0xFF332211
        assertEquals(0xFF332211, pixels.get()[0]);
        assertEquals(0xFF332211, pixels.get()[fake.width * fake.height - 1]);
        assertEquals(4, dims[0]); assertEquals(2, dims[1]);

        client.sendPointer(1, 2, 3);
        client.sendKey(0x41, true);
        client.sendCutText("hi");
        assertTrue("server must record the three input messages", fake.inputs.await(5, TimeUnit.SECONDS));
        byte[] pointer = fake.clientMessages.get(0);
        assertEquals(5, pointer[0]); assertEquals(1, pointer[1]); // type + button mask
        assertEquals(2, pointer[3]); assertEquals(3, pointer[5]); // x and y low bytes
        byte[] key = fake.clientMessages.get(1);
        assertEquals(4, key[0]); assertEquals(1, key[1]); assertEquals(0x41, key[7]); // type + down + keysym
        assertEquals("hi", fake.cutTextFromClient);

        client.close();
        assertTrue(events.stream().anyMatch(e -> e.startsWith("connected:4x2:tst")));
        assertTrue(events.stream().anyMatch(e -> e.equals("clipboard:clip")));
    }

    @Test public void rejectsNonVncServer() throws Exception {
        ServerSocket serverSocket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            try (Socket s = serverSocket.accept();
                 DataOutputStream out = new DataOutputStream(s.getOutputStream())) {
                out.write("HTTP/1.1 400\n".getBytes(StandardCharsets.ISO_8859_1)); out.flush();
            } catch (IOException ignored) {}
        });
        t.setDaemon(true); t.start();
        try {
            new VncClient("127.0.0.1", serverSocket.getLocalPort(), new VncClient.Listener() {
                public void onConnected(int w, int h, String n) {} public void onFramebuffer(int[] p, int w, int h) {}
                public void onResize(int w, int h) {} public void onClipboard(String x) {} public void onBell() {}
                public void onDisconnected(String r) {}
            });
            fail("connection to a non-VNC endpoint must fail");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("Not a VNC server"));
        } finally {
            serverSocket.close();
        }
    }
}
