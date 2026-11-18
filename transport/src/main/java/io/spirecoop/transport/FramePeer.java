package io.spirecoop.transport;

import io.spirecoop.core.Handshake;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

/** Bounded asynchronous TCP peer. No game callbacks on either IO thread. */
public final class FramePeer implements AutoCloseable {
    private final BlockingQueue<WireMessage> incoming = new ArrayBlockingQueue<WireMessage>(256);
    private final BlockingQueue<WireMessage> outgoing = new ArrayBlockingQueue<WireMessage>(256);
    private volatile Throwable failure;
    private volatile Socket socket;
    private volatile boolean closed;
    public FramePeer(final int port, final String session, final String player, final String token, final String hash) {
        Thread reader = new Thread(new Runnable() { public void run() {
            try {
                Socket connected = new Socket(); socket = connected;
                connected.connect(new InetSocketAddress(InetAddress.getByName(System.getProperty("spirecoop.remoteHost", "127.0.0.1")), port), 10000);
                connected.setSoTimeout(System.getProperty("spirecoop.sandbox") == null ? 120000 : 900000); connected.setTcpNoDelay(true);
                SocketFrames.write(connected, WireMessage.hello(session, player, token,
                        new Handshake(1, "combat-fixture-v1", hash)));
                Thread writer = new Thread(new Runnable() { public void run() {
                    try { while (!closed) {
                        WireMessage next = outgoing.poll(1, TimeUnit.SECONDS);
                        if (next != null) { SocketFrames.write(socket, next); }
                    } } catch (Throwable error) { fail(error); }
                } }, "spirecoop-frame-writer"); writer.setDaemon(true); writer.start();
                while (!closed) {
                    WireMessage next = BinaryCodec.read(connected.getInputStream());
                    if (next.getKind() == WireMessage.ERROR) { throw new IOException(next.getError()); }
                    if (!incoming.offer(next)) { throw new IOException("Inbound queue full"); }
                    if (next.getKind() == WireMessage.READY && "done".equals(next.getPlayerId())) { close(); return; }
                }
            } catch (Throwable error) { fail(error); }
        } }, "spirecoop-frame-reader"); reader.setDaemon(true); reader.start();
    }
    public void check() { if (failure != null) { throw new IllegalStateException("Network peer failed", failure); } }
    public WireMessage poll() { check(); return incoming.poll(); }
    public void send(WireMessage message) {
        check(); if (closed || !outgoing.offer(message)) { throw new IllegalStateException("Peer closed or outbound queue full"); }
    }
    private void fail(Throwable error) { if (!closed) { failure = error; close(); } }
    public void close() { closed = true; try { if (socket != null) { socket.close(); } } catch (IOException ignored) { } }
}
