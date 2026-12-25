package io.spirecoop.transport;

import io.spirecoop.core.Handshake;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** Single-connection asynchronous TCP peer for a full cooperative run (never touches game state on IO threads). */
public final class RunPeer implements AutoCloseable {
    private final BlockingQueue<RunWire> incoming = new ArrayBlockingQueue<RunWire>(512);
    private final BlockingQueue<RunWire> outgoing = new ArrayBlockingQueue<RunWire>(512);
    private volatile Throwable failure;
    private volatile Socket socket;
    private volatile boolean closed;

    public RunPeer(final int port, final String session, final String player, final String token, final String hash) {
        this(System.getProperty("spirecoop.remoteHost", "127.0.0.1"), port, session, player, token, hash);
    }

    public RunPeer(final String host, final int port, final String session, final String player, final String token, final String hash) {
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Socket connected = new Socket();
                    socket = connected;
                    connected.connect(new InetSocketAddress(InetAddress.getByName(host), port), 10000);
                    connected.setSoTimeout(180000);
                    connected.setTcpNoDelay(true);
                    RunWire.writeSocket(connected, RunWire.hello(session, player, token,
                            new Handshake(RunWire.PROTOCOL_VERSION, RunWire.MOD_VERSION, hash)));
                    Thread writer = new Thread(new Runnable() {
                        @Override public void run() {
                            try {
                                while (!closed) {
                                    RunWire next = outgoing.poll(1, TimeUnit.SECONDS);
                                    if (next != null) { RunWire.writeSocket(socket, next); }
                                }
                            } catch (Throwable error) { fail(error); }
                        }
                    }, "spirecoop-run-writer");
                    writer.setDaemon(true);
                    writer.start();
                    while (!closed) {
                        RunWire next = RunWire.read(connected.getInputStream());
                        if (next.kind == RunWire.ERROR) { throw new IOException(next.error); }
                        if (!incoming.offer(next)) { throw new IOException("Inbound run queue full"); }
                        if (next.kind == RunWire.READY && "done".equals(next.playerId)) { close(); return; }
                    }
                } catch (Throwable error) { fail(error); }
            }
        }, "spirecoop-run-reader");
        reader.setDaemon(true);
        reader.start();
    }

    public void check() {
        if (failure != null) { throw new IllegalStateException("Run peer failed", failure); }
    }

    public RunWire poll() {
        check();
        return incoming.poll();
    }

    public void send(RunWire msg) {
        check();
        if (closed || !outgoing.offer(msg)) { throw new IllegalStateException("Run peer closed or outbound queue full"); }
    }

    private void fail(Throwable error) {
        if (!closed) { failure = error; close(); }
    }

    @Override
    public void close() {
        closed = true;
        try { if (socket != null) { socket.close(); } } catch (IOException ignored) { }
    }
}
