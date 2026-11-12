package io.spirecoop.transport;

import io.spirecoop.core.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Uses real loopback sockets and an arithmetic test state, never Slay the Spire gameplay. */
public final class LoopbackSelfTest {
    private static final String SESSION = "diagnostic-session";
    private static final String HASH = Checksums.sha256("arithmetic-fixture-v1".getBytes(StandardCharsets.UTF_8));
    private static final Handshake HANDSHAKE = new Handshake(1, "0.1.0", HASH);
    private static int checks;

    public static void main(String[] args) throws Exception {
        codecBoundaries();
        twoPeersAndReplay();
        admissionRejections();
        identityAndSequenceRejections();
        checksumMismatch();
        admittedDisconnectAndBadFrame();
        blockedWriteDeadline();
        malformedSocketFrame();
        System.out.println("LoopbackSelfTest: PASS (" + checks + " checks; real TCP, two clients, arithmetic fixture only)");
    }

    private static Map<String, String> roster() {
        Map<String, String> tokens = new LinkedHashMap<String, String>();
        tokens.put("A", "capability-A"); tokens.put("B", "capability-B"); return tokens;
    }
    private static LoopbackHost host() throws IOException {
        return new LoopbackHost(SESSION, HANDSHAKE, roster(), new ArithmeticState());
    }
    private static Command intent(String player, long sequence, String type, int value) {
        return new Command(SESSION, player, sequence, type, ByteBuffer.allocate(4).putInt(value).array());
    }

    private static void twoPeersAndReplay() throws Exception {
        try (LoopbackHost host = host(); Client a = admitted(host, "A"); Client b = admitted(host, "B")) {
            final Command ca = intent("A", 1, "ADD", 3), cb = intent("B", 1, "MULTIPLY", 2);
            CountDownLatch start = new CountDownLatch(1);
            AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
            Thread ta = sender(a, ca, start, failure), tb = sender(b, cb, start, failure);
            ta.start(); tb.start(); start.countDown();
            ta.join(5000); tb.join(5000);
            require(!ta.isAlive() && !tb.isAlive(), "senders finish within deadline");
            if (failure.get() != null) { throw new AssertionError("Concurrent write failed", failure.get()); }
            Replica ra = new Replica(SESSION, new ArithmeticState()), rb = new Replica(SESSION, new ArithmeticState());
            List<OrderedCommand> observed = new ArrayList<OrderedCommand>();
            for (int i = 0; i < 2; i++) {
                OrderedCommand oa = a.read(WireMessage.ORDERED).getOrdered();
                OrderedCommand ob = b.read(WireMessage.ORDERED).getOrdered();
                require(oa.equals(ob), "peers receive identical host order");
                observed.add(oa); ra.apply(oa); rb.apply(ob);
            }
            require(ra.stateHash().equals(rb.stateHash()) && ra.stateHash().equals(host.getStateHash()), "three replicas converge");
            require(observed.equals(host.getTranscript()), "host transcript matches delivered order");
            a.send(WireMessage.command(ca));
            Replica.ApplyResult retry = ra.apply(a.read(WireMessage.ORDERED).getOrdered());
            require(!retry.isNew() && ra.lastSequence() == 2 && host.getLastSequence() == 2, "exact retry is not reapplied");
            a.send(WireMessage.checksum(SESSION, "A", retry.getSequence(), retry.getStateHash()));
            require(a.read(WireMessage.CHECKSUM).getHash().equals(retry.getStateHash()), "historical checksum verified by host");
            a.send(WireMessage.checksum(SESSION, "A", 2, ra.stateHash()));
            b.send(WireMessage.checksum(SESSION, "B", 2, rb.stateHash()));
            a.read(WireMessage.CHECKSUM); b.read(WireMessage.CHECKSUM);
            require(host.getChecksumCount() == 3, "both clients exchange checksums over TCP");
            Replica replay = new Replica(SESSION, new ArithmeticState());
            ByteArrayOutputStream recording = new ByteArrayOutputStream();
            for (OrderedCommand entry : host.getTranscript()) { BinaryCodec.write(recording, WireMessage.ordered(entry)); }
            ByteArrayInputStream replayInput = new ByteArrayInputStream(recording.toByteArray());
            while (replayInput.available() > 0) { replay.apply(BinaryCodec.read(replayInput).getOrdered()); }
            require(replay.stateHash().equals(ra.stateHash()), "offline serialized replay reproduces state");
            final Replica gap = new Replica(SESSION, new ArithmeticState());
            final OrderedCommand second = observed.get(1);
            rejectProtocol(new Runnable() { public void run() { gap.apply(second); } });
        }
    }

    private static Thread sender(final Client client, final Command command, final CountDownLatch start,
                                 final AtomicReference<Throwable> failure) {
        Thread result = new Thread(new Runnable() {
            public void run() {
                try {
                    if (!start.await(3, TimeUnit.SECONDS)) { throw new IOException("Start deadline expired"); }
                    client.send(WireMessage.command(command));
                } catch (Throwable error) { failure.compareAndSet(null, error); }
            }
        }, "loopback-test-sender");
        result.setDaemon(true); return result;
    }

    private static void admissionRejections() throws Exception {
        List<WireMessage> bad = Arrays.asList(
                WireMessage.hello(SESSION, "A", "capability-A", new Handshake(2, "0.1.0", HASH)),
                WireMessage.hello(SESSION, "A", "capability-A", new Handshake(1, "other", HASH)),
                WireMessage.hello(SESSION, "A", "capability-A", new Handshake(1, "0.1.0", repeat('0', 64))),
                WireMessage.hello("other-session", "A", "capability-A", HANDSHAKE),
                WireMessage.hello(SESSION, "A", "wrong-token", HANDSHAKE),
                WireMessage.hello(SESSION, "unknown", "capability-A", HANDSHAKE));
        for (WireMessage hello : bad) {
            try (LoopbackHost host = host(); Client client = new Client(host.getPort())) {
                client.send(hello); client.read(WireMessage.ERROR);
                require(host.getLastSequence() == 0, "rejected handshake does not mutate host");
            }
        }
        try (LoopbackHost host = host(); Client admitted = admitted(host, "A"); Client duplicate = new Client(host.getPort())) {
            duplicate.send(WireMessage.hello(SESSION, "A", "capability-A", HANDSHAKE));
            duplicate.read(WireMessage.ERROR);
        }
    }

    private static void identityAndSequenceRejections() throws Exception {
        Command[] bad = new Command[] {
                intent("B", 1, "ADD", 1), // Sender A cannot claim B, even though B is on the roster.
                intent("A", 2, "ADD", 1),
                new Command("other-session", "A", 1, "ADD", ByteBuffer.allocate(4).putInt(1).array())
        };
        for (Command command : bad) {
            try (LoopbackHost host = host(); Client a = admitted(host, "A"); Client b = admitted(host, "B")) {
                a.send(WireMessage.command(command)); a.read(WireMessage.ERROR);
                require(host.getLastSequence() == 0, "identity/session/gap rejected before sequence allocation");
                assertStopped(host, b, 0);
            }
        }
        try (LoopbackHost host = host(); Client a = admitted(host, "A"); Client b = admitted(host, "B")) {
            a.send(WireMessage.command(intent("A", 1, "ADD", 1)));
            a.read(WireMessage.ORDERED); b.read(WireMessage.ORDERED);
            String before = host.getStateHash();
            a.send(WireMessage.command(intent("A", 1, "ADD", 2))); a.read(WireMessage.ERROR);
            require(host.getLastSequence() == 1 && before.equals(host.getStateHash()), "conflicting retry rejected without mutation");
            assertStopped(host, b, 1);
        }
    }

    private static void checksumMismatch() throws Exception {
        try (LoopbackHost host = host(); Client a = admitted(host, "A"); Client b = admitted(host, "B")) {
            a.send(WireMessage.command(intent("A", 1, "ADD", 1)));
            a.read(WireMessage.ORDERED); b.read(WireMessage.ORDERED);
            a.send(WireMessage.checksum(SESSION, "A", 1, repeat('0', 64))); a.read(WireMessage.ERROR);
            require(host.getChecksumCount() == 0, "divergent checksum is not accepted");
            assertStopped(host, b, 1);
        }
    }

    private static void admittedDisconnectAndBadFrame() throws Exception {
        try (LoopbackHost host = host(); Client a = admitted(host, "A"); Client b = admitted(host, "B")) {
            a.socket.shutdownOutput(); // A real peer EOF must terminate B's session too.
            expectTermination(b);
            assertStopped(host, b, 0);
        }
        try (LoopbackHost host = host(); Client a = admitted(host, "A"); Client b = admitted(host, "B")) {
            DataOutputStream output = new DataOutputStream(a.socket.getOutputStream());
            output.writeInt(-1); output.flush();
            a.read(WireMessage.ERROR);
            assertStopped(host, b, 0);
        }
    }

    private static void assertStopped(LoopbackHost host, Client other, long expectedSequence) throws IOException {
        require(host.isFailed(), "admitted-peer failure is terminal before further commands");
        try { other.send(WireMessage.command(intent("B", 1, "ADD", 99))); }
        catch (IOException alreadyClosed) { }
        expectTermination(other);
        require(host.getLastSequence() == expectedSequence, "other peer cannot advance a terminated session");
    }

    private static void expectTermination(Client client) throws IOException {
        try {
            WireMessage message = BinaryCodec.read(client.socket.getInputStream());
            require(message.getKind() == WireMessage.ERROR, "terminated peer must not receive another ordered command");
        } catch (java.net.SocketTimeoutException timeout) {
            throw new AssertionError("Peer was not disconnected within deadline", timeout);
        } catch (IOException closed) { checks++; }
    }

    /** Fill a real peer's TCP receive window without consuming any host broadcasts. */
    private static void blockedWriteDeadline() throws Exception {
        Map<String, String> tokens = new LinkedHashMap<String, String>(); tokens.put("A", "capability-A");
        try (LoopbackHost host = new LoopbackHost(SESSION, HANDSHAKE, tokens, new PayloadState());
             final Client stalled = new Client(host.getPort(), 1024)) {
            stalled.send(WireMessage.hello(SESSION, "A", "capability-A", HANDSHAKE));
            stalled.read(WireMessage.READY);
            final AtomicReference<Throwable> terminal = new AtomicReference<Throwable>();
            final byte[] payload = new byte[Command.MAX_PAYLOAD_BYTES];
            Thread producer = new Thread(new Runnable() {
                public void run() {
                    try {
                        for (int i = 1; i <= 256; i++) {
                            stalled.send(WireMessage.command(new Command(SESSION, "A", i, "BYTES", payload)));
                        }
                    } catch (Throwable closed) { terminal.set(closed); }
                }
            }, "loopback-stalled-reader");
            producer.setDaemon(true);
            long started = System.nanoTime(); producer.start();
            producer.join(LoopbackHost.WRITE_TIMEOUT_MS + 5000L);
            require(!producer.isAlive(), "write watchdog releases a real socket backpressure stall");
            require(terminal.get() instanceof IOException, "stalled peer observes socket closure");
            require(host.isFailed(), "timed-out broadcast terminally fails the session");
            require(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < LoopbackHost.WRITE_TIMEOUT_MS + 5000L,
                    "write termination is bounded independently of read timeout");
        }
    }

    private static void malformedSocketFrame() throws Exception {
        try (LoopbackHost host = host(); Client client = new Client(host.getPort())) {
            DataOutputStream output = new DataOutputStream(client.socket.getOutputStream());
            output.writeInt(BinaryCodec.MAX_FRAME_BYTES + 1); output.flush();
            client.read(WireMessage.ERROR);
        }
    }

    private static void codecBoundaries() throws Exception {
        byte[] largest = new byte[Command.MAX_PAYLOAD_BYTES]; Arrays.fill(largest, (byte) 0x5a);
        Command max = new Command(SESSION, "A", 1, "BYTES", largest);
        require(roundtrip(WireMessage.command(max)).getCommand().equals(max), "maximum payload roundtrip");
        WireMessage hello = roundtrip(WireMessage.hello(SESSION, "A", "capability-A", HANDSHAKE));
        HANDSHAKE.requireCompatible(hello.getHandshake());
        require(hello.getToken().equals("capability-A"), "hello roundtrip");
        rejectBytes(ByteBuffer.allocate(4).putInt(-1).array());
        rejectBytes(ByteBuffer.allocate(4).putInt(BinaryCodec.MAX_FRAME_BYTES + 1).array());
        rejectBytes(frame(new byte[] {0, 0, 0, 2, WireMessage.READY})); // Wire version mismatch.
        rejectBytes(frame(new byte[] {0, 0, 0, 1, 127}));
        rejectBytes(new byte[] {0, 0, 0, 5, 0, 0}); // Truncation.
        ByteArrayOutputStream valid = new ByteArrayOutputStream();
        BinaryCodec.write(valid, WireMessage.ready(SESSION, "A"));
        byte[] trailing = Arrays.copyOf(valid.toByteArray(), valid.size() + 1);
        ByteBuffer.wrap(trailing).putInt(trailing.length - 4); rejectBytes(trailing);
        ByteArrayOutputStream bodyBytes = new ByteArrayOutputStream();
        DataOutputStream body = new DataOutputStream(bodyBytes);
        body.writeInt(1); body.writeByte(WireMessage.COMMAND);
        putString(body, SESSION); putString(body, "A"); body.writeLong(1); putString(body, "ADD");
        body.writeInt(Command.MAX_PAYLOAD_BYTES + 1); rejectBytes(frame(bodyBytes.toByteArray()));
        bodyBytes.reset(); body = new DataOutputStream(bodyBytes);
        body.writeInt(1); body.writeByte(WireMessage.ERROR); body.writeInt(1); body.writeByte(0xff);
        rejectBytes(frame(bodyBytes.toByteArray()));
        bodyBytes.reset(); body = new DataOutputStream(bodyBytes);
        body.writeInt(1); body.writeByte(WireMessage.ERROR); body.writeInt(Integer.MAX_VALUE);
        rejectBytes(frame(bodyBytes.toByteArray()));
    }

    private static WireMessage roundtrip(WireMessage message) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); BinaryCodec.write(bytes, message);
        return BinaryCodec.read(new ByteArrayInputStream(bytes.toByteArray()));
    }
    private static byte[] frame(byte[] body) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(body.length); out.write(body); return bytes.toByteArray();
    }
    private static void putString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8); out.writeInt(bytes.length); out.write(bytes);
    }
    private static void rejectBytes(byte[] bytes) throws IOException {
        try { BinaryCodec.read(new ByteArrayInputStream(bytes)); }
        catch (IOException expected) { checks++; return; }
        throw new AssertionError("Malformed frame was accepted");
    }
    private static void rejectProtocol(Runnable operation) {
        try { operation.run(); }
        catch (ProtocolException expected) { checks++; return; }
        throw new AssertionError("Protocol violation was accepted");
    }
    private static void require(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); } checks++;
    }
    private static String repeat(char value, int length) { char[] chars = new char[length]; Arrays.fill(chars, value); return new String(chars); }

    private static Client admitted(LoopbackHost host, String player) throws IOException {
        Client client = new Client(host.getPort());
        try {
            client.send(WireMessage.hello(SESSION, player, "capability-" + player, HANDSHAKE));
            WireMessage ready = client.read(WireMessage.READY);
            require(SESSION.equals(ready.getSessionId()) && player.equals(ready.getPlayerId()), "admission confirms identity");
            return client;
        } catch (IOException | RuntimeException | Error failure) { client.close(); throw failure; }
    }
    private static final class Client implements AutoCloseable {
        final Socket socket;
        Client(int port) throws IOException {
            this(port, 0);
        }
        Client(int port, int receiveBufferBytes) throws IOException {
            socket = new Socket();
            try {
                if (receiveBufferBytes > 0) { socket.setReceiveBufferSize(receiveBufferBytes); }
                socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
                socket.setSoTimeout(LoopbackHost.SOCKET_TIMEOUT_MS); socket.setTcpNoDelay(true);
            } catch (IOException failure) { socket.close(); throw failure; }
        }
        void send(WireMessage message) throws IOException { BinaryCodec.write(socket.getOutputStream(), message); }
        WireMessage read(int kind) throws IOException {
            WireMessage message = BinaryCodec.read(socket.getInputStream());
            require(message.getKind() == kind, "unexpected message kind " + message.getKind() + ", expected " + kind);
            return message;
        }
        public void close() throws IOException { socket.close(); }
    }
    private static final class PayloadState implements CanonicalState {
        long bytes;
        public void apply(Command command) { bytes += command.getPayload().length; }
        public byte[] canonicalBytes() { return ByteBuffer.allocate(8).putLong(bytes).array(); }
    }
    private static final class ArithmeticState implements CanonicalState {
        long value = 7;
        public void apply(Command command) {
            byte[] payload = command.getPayload();
            if (payload.length != 4) { throw new IllegalArgumentException("Expected an integer payload"); }
            int operand = ByteBuffer.wrap(payload).getInt();
            if ("ADD".equals(command.getType())) { value = Math.addExact(value, operand); }
            else if ("MULTIPLY".equals(command.getType())) { value = Math.multiplyExact(value, operand); }
            else { throw new IllegalArgumentException("Unsupported arithmetic fixture command"); }
        }
        public byte[] canonicalBytes() { return ByteBuffer.allocate(8).putLong(value).array(); }
    }
}
