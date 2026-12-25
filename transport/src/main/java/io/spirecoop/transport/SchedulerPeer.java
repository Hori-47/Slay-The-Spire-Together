package io.spirecoop.transport;

import io.spirecoop.core.Handshake;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** Bounded asynchronous TCP peer for SchedulerRelay. Never touches game objects on IO threads. */
public final class SchedulerPeer implements AutoCloseable {
    private final BlockingQueue<SchedulerWire> incoming = new ArrayBlockingQueue<SchedulerWire>(256);
    private final BlockingQueue<SchedulerWire> outgoing = new ArrayBlockingQueue<SchedulerWire>(256);
    private volatile Throwable failure;
    private volatile Socket socket;
    private volatile boolean closed;

    public SchedulerPeer(final int port, final String session, final String player, final String token, final String hash) {
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Socket connected = new Socket();
                    socket = connected;
                    connected.connect(new InetSocketAddress(
                            InetAddress.getByName(System.getProperty("spirecoop.remoteHost", "127.0.0.1")), port), 10000);
                    connected.setSoTimeout(120000);
                    connected.setTcpNoDelay(true);
                    SchedulerWire.writeSocket(connected, SchedulerWire.hello(session, player, token,
                            new Handshake(SchedulerWire.PROTOCOL_VERSION, SchedulerWire.MOD_VERSION, hash)));
                    Thread writer = new Thread(new Runnable() {
                        @Override public void run() {
                            try {
                                while (!closed) {
                                    SchedulerWire next = outgoing.poll(1, TimeUnit.SECONDS);
                                    if (next != null) {
                                        SchedulerWire.writeSocket(socket, next);
                                    }
                                }
                            } catch (Throwable error) {
                                fail(error);
                            }
                        }
                    }, "spirecoop-scheduler-writer");
                    writer.setDaemon(true);
                    writer.start();
                    while (!closed) {
                        SchedulerWire next = SchedulerWire.read(connected.getInputStream());
                        if (next.kind == SchedulerWire.ERROR) {
                            throw new IOException(next.error);
                        }
                        if (!incoming.offer(next)) {
                            throw new IOException("Inbound scheduler queue full");
                        }
                        if (next.kind == SchedulerWire.READY && "done".equals(next.playerId)) {
                            close();
                            return;
                        }
                    }
                } catch (Throwable error) {
                    fail(error);
                }
            }
        }, "spirecoop-scheduler-reader");
        reader.setDaemon(true);
        reader.start();
    }

    public void check() {
        if (failure != null) {
            throw new IllegalStateException("Scheduler peer failed", failure);
        }
    }

    public SchedulerWire poll() {
        check();
        return incoming.poll();
    }

    public void send(SchedulerWire message) {
        check();
        if (closed || !outgoing.offer(message)) {
            throw new IllegalStateException("Scheduler peer closed or outbound queue full");
        }
    }

    private void fail(Throwable error) {
        if (!closed) {
            failure = error;
            close();
        }
    }

    @Override
    public void close() {
        closed = true;
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) { }
    }
}
