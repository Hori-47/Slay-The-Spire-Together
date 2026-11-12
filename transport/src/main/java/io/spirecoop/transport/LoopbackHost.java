package io.spirecoop.transport;

import io.spirecoop.core.*;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local diagnostic host, NOT a playable game server or a public/LAN service.
 * Fixed roster, no late join, no reconnect or state transfer. Tokens are pre-shared
 * test capabilities, not Steam authentication; this unencrypted protocol is loopback-only.
 */
public final class LoopbackHost implements AutoCloseable {
    public static final int SOCKET_TIMEOUT_MS = 5000;
    public static final int WRITE_TIMEOUT_MS = 2000;
    private final String sessionId;
    private final Handshake expected;
    private final Map<String, String> tokens;
    private final HostSequencer sequencer;
    private final Replica replica;
    private final ServerSocket listener;
    private final Thread acceptThread;
    private final ExecutorService workers;
    private final ScheduledExecutorService writeTimer;
    private final Semaphore capacity;
    private final Object lock = new Object();
    private final Map<String, Peer> peers = new LinkedHashMap<String, Peer>();
    private final List<Socket> sockets = new CopyOnWriteArrayList<Socket>();
    private final List<OrderedCommand> transcript = new ArrayList<OrderedCommand>();
    private final Map<Long, String> hashes = new HashMap<Long, String>();
    private volatile boolean closed;
    private boolean failed;
    private int checksumCount;

    public LoopbackHost(String sessionId, Handshake expected, Map<String, String> playerTokens,
                        CanonicalState hostState) throws IOException {
        this.sessionId = WireMessage.identifier(sessionId);
        if (expected == null || playerTokens == null || playerTokens.isEmpty() || playerTokens.size() > 4) {
            throw new IllegalArgumentException("Expected handshake and a roster of 1..4 players are required");
        }
        expected.requireCompatible(expected);
        this.expected = expected;
        this.tokens = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : playerTokens.entrySet()) {
            tokens.put(WireMessage.identifier(entry.getKey()), WireMessage.identifier(entry.getValue()));
        }
        sequencer = new HostSequencer(sessionId, tokens.keySet());
        replica = new Replica(sessionId, hostState);
        capacity = new Semaphore(tokens.size() + 2);
        workers = Executors.newFixedThreadPool(tokens.size() + 2, new ThreadFactory() {
            public Thread newThread(Runnable action) {
                Thread thread = new Thread(action, "spire-coop-local-peer"); thread.setDaemon(true); return thread;
            }
        });
        writeTimer = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            public Thread newThread(Runnable action) {
                Thread thread = new Thread(action, "spire-coop-write-deadline"); thread.setDaemon(true); return thread;
            }
        });
        listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        acceptThread = new Thread(new Runnable() { public void run() { acceptLoop(); } }, "spire-coop-local-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public int getPort() { return listener.getLocalPort(); }
    public String getStateHash() { synchronized (lock) { return replica.stateHash(); } }
    public long getLastSequence() { synchronized (lock) { return sequencer.lastSequence(); } }
    public int getChecksumCount() { synchronized (lock) { return checksumCount; } }
    public boolean isFailed() { synchronized (lock) { return failed; } }
    public List<OrderedCommand> getTranscript() {
        synchronized (lock) { return Collections.unmodifiableList(new ArrayList<OrderedCommand>(transcript)); }
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                final Socket socket = listener.accept();
                if (!capacity.tryAcquire()) { closeQuietly(socket); continue; }
                sockets.add(socket);
                try {
                    socket.setSoTimeout(SOCKET_TIMEOUT_MS);
                    socket.setSendBufferSize(4096); // Keep diagnostic backpressure bounded and observable.
                    socket.setTcpNoDelay(true);
                    workers.execute(new Runnable() { public void run() { serve(socket); } });
                } catch (IOException | RejectedExecutionException failure) {
                    sockets.remove(socket); closeQuietly(socket); capacity.release();
                }
            } catch (IOException ended) {
                if (!closed) { close(); }
                return;
            }
        }
    }

    private void serve(Socket socket) {
        Peer peer = null;
        try {
            WireMessage hello = BinaryCodec.read(socket.getInputStream());
            if (hello.getKind() != WireMessage.HELLO) { throw new ProtocolException("HELLO required"); }
            expected.requireCompatible(hello.getHandshake());
            synchronized (lock) {
                String token = tokens.get(hello.getPlayerId());
                if (closed || failed || !sessionId.equals(hello.getSessionId()) || token == null
                        || !token.equals(hello.getToken()) || peers.containsKey(hello.getPlayerId())
                        || sequencer.lastSequence() != 0) {
                    throw new ProtocolException("Session admission rejected");
                }
                peer = new Peer(hello.getPlayerId(), socket);
                peers.put(peer.playerId, peer);
                try { write(socket, WireMessage.ready(sessionId, peer.playerId)); }
                catch (IOException failure) { failSessionLocked(socket); throw failure; }
            }
            while (!closed) {
                WireMessage message = BinaryCodec.read(socket.getInputStream());
                synchronized (lock) {
                    try {
                        if (closed || failed) { throw new ProtocolException("Host session is closed or failed"); }
                        if (message.getKind() == WireMessage.COMMAND) {
                            accept(peer, message.getCommand());
                        } else if (message.getKind() == WireMessage.CHECKSUM) {
                            check(peer, message);
                        } else { throw new ProtocolException("Unexpected client message"); }
                    } catch (IOException | RuntimeException | Error failure) {
                        // Commit the terminal state before another peer can acquire this lock.
                        failSessionLocked(socket);
                        throw failure;
                    }
                }
            }
        } catch (IOException | RuntimeException rejected) {
            // Read/parse errors and disconnects occur outside lock; once observed, end the session.
            synchronized (lock) { if (peer != null) { failSessionLocked(socket); } }
            if (!closed) {
                try { write(socket, WireMessage.error("REJECTED")); }
                catch (IOException ignored) { }
            }
        } finally {
            synchronized (lock) {
                if (peer != null) { failSessionLocked(socket); }
                if (peer != null && peers.get(peer.playerId) == peer) { peers.remove(peer.playerId); }
            }
            sockets.remove(socket);
            closeQuietly(socket);
            capacity.release();
        }
    }

    /** Caller owns lock, so assignment and broadcast order cannot race between peers. */
    private void accept(Peer sender, Command command) throws IOException {
        if (!sender.playerId.equals(command.getPlayerId()) || !sessionId.equals(command.getSessionId())) {
            throw new ProtocolException("Command identity does not match its admitted connection");
        }
        if (peers.size() != tokens.size()) { throw new ProtocolException("Full roster must be connected"); }
        OrderedCommand ordered = sequencer.accept(command);
        Replica.ApplyResult applied;
        applied = replica.apply(ordered);
        if (!applied.isNew()) {
            // Exact retry is acknowledged only to its sender; it never re-executes.
            write(sender.socket, WireMessage.ordered(ordered));
            return;
        }
        transcript.add(ordered);
        hashes.put(applied.getSequence(), applied.getStateHash());
        for (Peer recipient : peers.values()) { write(recipient.socket, WireMessage.ordered(ordered)); }
    }

    private void check(Peer sender, WireMessage checksum) throws IOException {
        String expectedHash = hashes.get(checksum.getSequence());
        if (!sender.playerId.equals(checksum.getPlayerId()) || !sessionId.equals(checksum.getSessionId())
                || expectedHash == null || !expectedHash.equals(checksum.getHash())) {
            throw new ProtocolException("Checksum boundary, identity or state mismatch");
        }
        checksumCount++;
        write(sender.socket, checksum); // Explicit successful verification response.
    }

    /** Must run under lock. Preserve the offender briefly for a bounded rejection response. */
    private void failSessionLocked(Socket offender) {
        if (failed) { return; }
        failed = true;
        for (Socket socket : sockets) { if (socket != offender) { closeQuietly(socket); } }
    }

    /** SO_TIMEOUT covers reads only. This independent timer closes a blocked writer's socket. */
    private void write(final Socket socket, WireMessage message) throws IOException {
        final AtomicBoolean finished = new AtomicBoolean();
        final ScheduledFuture<?> deadline;
        try {
            deadline = writeTimer.schedule(new Runnable() {
                public void run() {
                    if (finished.compareAndSet(false, true)) { closeQuietly(socket); }
                }
            }, WRITE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopped) {
            closeQuietly(socket);
            throw new IOException("Host writer is closed", stopped);
        }
        try { BinaryCodec.write(socket.getOutputStream(), message); }
        finally {
            finished.compareAndSet(false, true);
            deadline.cancel(false);
        }
    }

    @Override
    public void close() {
        closed = true;
        try { listener.close(); } catch (IOException ignored) { }
        for (Socket socket : sockets) { closeQuietly(socket); }
        workers.shutdownNow();
        writeTimer.shutdownNow();
    }
    private static void closeQuietly(Socket socket) { try { socket.close(); } catch (IOException ignored) { } }
    private static final class Peer {
        final String playerId;
        final Socket socket;
        Peer(String playerId, Socket socket) { this.playerId = playerId; this.socket = socket; }
    }
}
