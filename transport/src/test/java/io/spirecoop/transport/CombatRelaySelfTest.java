package io.spirecoop.transport;

import io.spirecoop.core.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Negative socket tests for the asynchronous combat coordinator. */
public final class CombatRelaySelfTest {
    public static void main(String[] args) throws Exception {
        for (int scenario = 0; scenario < 6; scenario++) { reject(scenario); }
        System.out.println("CombatRelaySelfTest: PASS (4 fail-stop, queued intents, finish while queued; real TCP)");
    }
    private static void reject(final int scenario) throws Exception {
        final Path portFile = Files.createTempDirectory("spirecoop-relay-test-").resolve("port");
        final String hash = Checksums.sha256(new byte[0]);
        final AtomicReference<Throwable> result = new AtomicReference<Throwable>();
        Thread server = new Thread(new Runnable() { public void run() {
            try { CombatRelay.main(scenario == 5 ? new String[]{portFile.toString(), "test", "token", hash, "sandbox"}
                    : new String[]{portFile.toString(), "test", "token", hash}); }
            catch (Throwable error) { result.set(error); }
        } }); server.setDaemon(true); server.start();
        long deadline = System.nanoTime() + 5000000000L;
        while (!Files.exists(portFile)) {
            if (System.nanoTime() > deadline) { throw new AssertionError("No relay port"); }
            Thread.sleep(10);
        }
        int port = Integer.parseInt(new String(Files.readAllBytes(portFile), StandardCharsets.UTF_8));
        try (Socket a = new Socket("127.0.0.1", port); Socket b = new Socket("127.0.0.1", port)) {
            a.setSoTimeout(5000); b.setSoTimeout(5000);
            send(a, WireMessage.hello("test", "A", "token", new Handshake(1, "combat-fixture-v1", hash)));
            send(b, WireMessage.hello("test", "B", "token", new Handshake(1, "combat-fixture-v1", hash)));
            expect(a, WireMessage.READY); expect(b, WireMessage.READY);
            send(a, WireMessage.command(new Command("test", "A", 1, "PLAY_CARD", new byte[]{1})));
            expect(a, WireMessage.ORDERED); expect(b, WireMessage.ORDERED);
            if (scenario >= 4) {
                send(b, WireMessage.command(new Command("test", "B", 1, "PLAY_CARD", new byte[]{2})));
                for (int sequence = 1; sequence <= (scenario == 5 ? 2 : 9); sequence++) {
                    if (sequence > 1) {
                        if (sequence > 2) { send(a, WireMessage.command(new Command("test", "A", sequence-1, "PLAY_CARD", new byte[]{3}))); }
                        WireMessage left = BinaryCodec.read(a.getInputStream()), right = BinaryCodec.read(b.getInputStream());
                        if (left.getKind() != WireMessage.ORDERED || !left.getOrdered().equals(right.getOrdered())
                                || left.getOrdered().getGlobalSequence() != sequence) { throw new AssertionError("Queue ordering mismatch"); }
                    }
                    if (scenario == 5 && sequence == 2) {
                        send(a, WireMessage.ready("test", "A")); send(b, WireMessage.ready("test", "B"));
                    }
                    send(a, WireMessage.checksum("test", "A", sequence, hash));
                    send(b, WireMessage.checksum("test", "B", sequence, hash));
                    expect(a, WireMessage.CHECKSUM); expect(b, WireMessage.CHECKSUM);
                }
                if (scenario != 5) { send(a, WireMessage.ready("test", "A")); send(b, WireMessage.ready("test", "B")); }
                expect(a, WireMessage.READY); expect(b, WireMessage.READY);
                server.join(5000);
                if (server.isAlive() || result.get() != null) { throw new AssertionError("Queued session did not finish", result.get()); }
                return;
            }
            if (scenario == 0) {
                // B cannot answer A's choice, even with a correctly encoded A identity.
                send(b, WireMessage.choice(WireMessage.CHOICE, new PlayerChoice("test", "A", 1, 1, new byte[]{1})));
            } else if (scenario == 1) {
                send(a, WireMessage.checksum("test", "A", 1, hash));
                send(b, WireMessage.checksum("test", "B", 1, Checksums.sha256(new byte[]{1})));
            } else if (scenario == 2) {
                send(a, WireMessage.choice(WireMessage.CHOICE_WAIT, new PlayerChoice("test", "A", 2, 1, new byte[0])));
            } else {
                // No result can be accepted before a waiting choice has been confirmed.
                send(a, WireMessage.choice(WireMessage.CHOICE_WAIT, new PlayerChoice("test", "A", 1, 1, new byte[0])));
                send(a, WireMessage.checksum("test", "A", 1, hash));
            }
            expect(a, WireMessage.ERROR); expect(b, WireMessage.ERROR);
            server.join(5000);
            if (server.isAlive() || result.get() == null) { throw new AssertionError("Relay did not fail stop"); }
        } finally { Files.deleteIfExists(portFile); Files.deleteIfExists(portFile.resolveSibling("replay.frames")); Files.deleteIfExists(portFile.getParent()); }
    }
    private static void send(Socket socket, WireMessage message) throws Exception { BinaryCodec.write(socket.getOutputStream(), message); }
    private static void expect(Socket socket, int kind) throws Exception {
        if (BinaryCodec.read(socket.getInputStream()).getKind() != kind) { throw new AssertionError("Wrong response kind"); }
    }
}
