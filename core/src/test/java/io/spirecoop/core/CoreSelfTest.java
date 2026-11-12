package io.spirecoop.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** No dependencies and no -ea requirement. Run with java io.spirecoop.core.CoreSelfTest. */
public final class CoreSelfTest {
    private static int checks;

    public static void main(String[] args) {
        immutableCommandsAndCanonicalBytes();
        sequencingAndRetries();
        concurrentHostSubmission();
        replayAndDivergence();
        replicaRejectsMalformedStreams();
        failedSimulationCannotResume();
        handshakeChecks();
        System.out.println("CoreSelfTest passed: " + checks + " checks");
    }

    private static void immutableCommandsAndCanonicalBytes() {
        byte[] source = new byte[] {1, 2};
        Command command = new Command("session", "alice", 1, "PLAY", source);
        source[0] = 9;
        byte[] returned = command.getPayload();
        returned[1] = 9;
        check(Arrays.equals(command.getPayload(), new byte[] {1, 2}), "Payload is defensively copied");
        Command same = new Command("session", "alice", 1, "PLAY", new byte[] {1, 2});
        check(command.equals(same) && command.hashCode() == same.hashCode(), "Value equality");
        check(Arrays.equals(command.canonicalBytes(), same.canonicalBytes()), "Canonical encoding is stable");
        Command different = new Command("session", "alice", 1, "PLAY", new byte[] {1, 3});
        check(!Arrays.equals(command.canonicalBytes(), different.canonicalBytes()), "Payload participates in canonical encoding");
        check(Checksums.sha256(new byte[0]).equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"), "SHA-256 standard vector");
        rejects(IllegalArgumentException.class, () -> new Command("s", "a", 0, "PLAY", new byte[0]));
        rejects(IllegalArgumentException.class, () -> new Command("s", "a", 1, "PLAY", new byte[Command.MAX_PAYLOAD_BYTES + 1]));
        rejects(IllegalArgumentException.class, () -> new Command("s", "\ud800", 1, "PLAY", new byte[0]));
        rejects(IllegalArgumentException.class, () -> new OrderedCommand(0, command));
    }

    private static void sequencingAndRetries() {
        HostSequencer host = new HostSequencer("session", Arrays.asList("alice", "bob"), 3);
        OrderedCommand first = host.accept(cmd("alice", 1, "ADD", "2"));
        OrderedCommand second = host.accept(cmd("bob", 1, "MULTIPLY", "3"));
        check(first.getGlobalSequence() == 1 && second.getGlobalSequence() == 2, "Host serializes different players");
        check(host.accept(cmd("alice", 1, "ADD", "2")).equals(first), "Identical retry is idempotent");
        check(host.lastSequence() == 2, "Retry does not consume global sequence");
        rejects(ProtocolException.class, () -> host.accept(cmd("alice", 1, "ADD", "9")));
        rejects(ProtocolException.class, () -> host.accept(cmd("alice", 3, "ADD", "2")));
        rejects(ProtocolException.class, () -> host.accept(cmd("mallory", 1, "ADD", "2")));
        rejects(ProtocolException.class, () -> host.accept(new Command("other", "alice", 2, "ADD", new byte[] {2})));
        check(host.accept(cmd("alice", 2, "ADD", "5")).getGlobalSequence() == 3, "Rejected messages do not mutate host sequence");
        rejects(ProtocolException.class, () -> host.accept(cmd("bob", 2, "ADD", "1")));
        check(host.accept(cmd("alice", 1, "ADD", "2")).equals(first), "Old retry still works at history limit");
        rejects(IllegalArgumentException.class, () -> new HostSequencer("session", Arrays.asList("alice", "alice")));
    }

    private static void replayAndDivergence() {
        HostSequencer host = new HostSequencer("session", Arrays.asList("alice", "bob"));
        List<OrderedCommand> log = new ArrayList<OrderedCommand>();
        log.add(host.accept(cmd("alice", 1, "ADD", "2")));
        log.add(host.accept(cmd("bob", 1, "MULTIPLY", "3")));
        log.add(host.accept(cmd("alice", 2, "ADD", "4")));
        log.add(host.accept(cmd("bob", 2, "MULTIPLY", "2")));
        CounterState firstState = new CounterState();
        Replica first = new Replica("session", firstState);
        Replica second = new Replica("session", new CounterState());
        List<String> expectedHashes = new ArrayList<String>();
        for (OrderedCommand event : log) {
            Replica.ApplyResult result = first.apply(event);
            expectedHashes.add(result.getStateHash());
            check(result.isNew(), "First delivery is applied");
            check(result.getStateHash().equals(second.apply(event).getStateHash()), "Two independent replicas agree at every boundary");
        }
        check(firstState.value == 26, "Noncommutative actions applied in exact order");
        check(firstState.calls == 4, "Exactly one state mutation per action");
        Replica.ApplyResult duplicate = first.apply(log.get(0));
        check(!duplicate.isNew() && duplicate.getStateHash().equals(expectedHashes.get(0)), "Retry returns original boundary digest");
        check(firstState.calls == 4 && first.lastSequence() == 4, "Old retries never rerun actions");
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            Replica replay = new Replica("session", new CounterState());
            for (int i = 0; i < log.size(); i++) {
                check(replay.apply(log.get(i)).getStateHash().equals(expectedHashes.get(i)), "Replay is locale independent");
            }
        } finally {
            Locale.setDefault(original);
        }
        CounterState divergentState = new CounterState();
        divergentState.value = 2;
        Replica divergent = new Replica("session", divergentState);
        check(!divergent.apply(log.get(0)).getStateHash().equals(expectedHashes.get(0)), "Different simulation state produces a different digest");
    }

    private static void concurrentHostSubmission() {
        final HostSequencer host = new HostSequencer("session", Arrays.asList("alice", "bob"));
        final List<OrderedCommand> accepted = Collections.synchronizedList(new ArrayList<OrderedCommand>());
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
        List<Thread> threads = new ArrayList<Thread>();
        for (final String player : Arrays.asList("alice", "bob")) {
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 1; i <= 200; i++) {
                        accepted.add(host.accept(cmd(player, i, "ADD", "1")));
                    }
                } catch (Throwable error) {
                    failure.compareAndSet(null, error);
                }
            }, "core-test-" + player);
            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }
        start.countDown();
        for (Thread thread : threads) {
            try {
                thread.join(5000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Concurrency test interrupted", interrupted);
            }
            check(!thread.isAlive(), "Concurrent submissions complete without deadlock");
        }
        if (failure.get() != null) { throw new AssertionError("Concurrent submission failed", failure.get()); }
        Collections.sort(accepted, new Comparator<OrderedCommand>() {
            public int compare(OrderedCommand left, OrderedCommand right) {
                return Long.compare(left.getGlobalSequence(), right.getGlobalSequence());
            }
        });
        check(accepted.size() == 400 && host.lastSequence() == 400, "Concurrent intents are neither lost nor duplicated");
        Replica replica = new Replica("session", new CounterState());
        for (int i = 0; i < accepted.size(); i++) {
            check(accepted.get(i).getGlobalSequence() == i + 1, "Concurrent global order has no gaps or collisions");
            replica.apply(accepted.get(i));
        }
        check(replica.lastSequence() == 400, "Concurrent host log obeys each player's sequence");
    }

    private static void replicaRejectsMalformedStreams() {
        CounterState state = new CounterState();
        Replica replica = new Replica("session", state, 2);
        rejects(ProtocolException.class, () -> replica.apply(new OrderedCommand(2, cmd("alice", 1, "ADD", "2"))));
        check(state.calls == 0, "Gap detection occurs before state mutation");
        rejects(ProtocolException.class, () -> replica.apply(new OrderedCommand(1, cmd("alice", 2, "ADD", "2"))));
        replica.apply(new OrderedCommand(1, cmd("alice", 1, "ADD", "2")));
        rejects(ProtocolException.class, () -> replica.apply(new OrderedCommand(1, cmd("alice", 1, "ADD", "9"))));
        rejects(ProtocolException.class, () -> replica.apply(new OrderedCommand(2, cmd("alice", 1, "ADD", "2"))));
        replica.apply(new OrderedCommand(2, cmd("bob", 1, "MULTIPLY", "3")));
        rejects(ProtocolException.class, () -> replica.apply(new OrderedCommand(3, cmd("alice", 2, "ADD", "1"))));
        check(state.value == 9 && state.calls == 2, "Malformed streams do not alter state");
    }

    private static void failedSimulationCannotResume() {
        Replica replica = new Replica("session", new CanonicalState() {
            private int value;
            public void apply(Command command) {
                value++;
                throw new IllegalStateException("Partial game-adapter failure");
            }
            public byte[] canonicalBytes() { return new byte[] {(byte) value}; }
        });
        OrderedCommand event = new OrderedCommand(1, cmd("alice", 1, "ADD", "1"));
        rejects(ProtocolException.class, () -> replica.apply(event));
        check(replica.isFailed() && replica.lastSequence() == 0, "Partially mutated adapter poisons replica");
        rejects(ProtocolException.class, () -> replica.apply(event));
        rejects(ProtocolException.class, () -> replica.stateHash());
        Replica invalidSnapshot = new Replica("session", new CanonicalState() {
            private boolean mutated;
            public void apply(Command command) { mutated = true; }
            public byte[] canonicalBytes() { return mutated ? null : new byte[0]; }
        });
        rejects(ProtocolException.class, () -> invalidSnapshot.apply(event));
        check(invalidSnapshot.isFailed(), "Failure to serialize updated state also poisons replica");
    }

    private static void handshakeChecks() {
        String digest = Checksums.sha256("game manifest".getBytes(StandardCharsets.UTF_8));
        Handshake local = new Handshake(1, "0.1.0", digest);
        local.requireCompatible(new Handshake(1, "0.1.0", digest));
        check(true, "Identical handshake accepted");
        rejects(ProtocolException.class, () -> local.requireCompatible(new Handshake(2, "0.1.0", digest)));
        rejects(ProtocolException.class, () -> local.requireCompatible(new Handshake(1, "0.2.0", digest)));
        rejects(ProtocolException.class, () -> local.requireCompatible(new Handshake(1, "0.1.0", Checksums.sha256(new byte[0]))));
        rejects(ProtocolException.class, () -> new Handshake(2, "0.1.0", digest).requireCompatible(new Handshake(2, "0.1.0", digest)));
        rejects(IllegalArgumentException.class, () -> new Handshake(1, "0.1.0", "unverified"));
    }

    private static Command cmd(String player, long sequence, String type, String value) {
        return new Command("session", player, sequence, type, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
        checks++;
    }

    private static void rejects(Class<? extends Throwable> expected, Runnable operation) {
        try {
            operation.run();
        } catch (Throwable actual) {
            if (!expected.isInstance(actual)) {
                throw new AssertionError("Expected " + expected.getName() + " but received " + actual, actual);
            }
            checks++;
            return;
        }
        throw new AssertionError("Expected rejection: " + expected.getName());
    }

    private static final class CounterState implements CanonicalState {
        private int value = 1;
        private int calls;
        public void apply(Command command) {
            int amount = Integer.parseInt(new String(command.getPayload(), StandardCharsets.UTF_8));
            if ("ADD".equals(command.getType())) { value += amount; }
            else if ("MULTIPLY".equals(command.getType())) { value *= amount; }
            else { throw new IllegalArgumentException("Unknown action type"); }
            calls++;
        }
        public byte[] canonicalBytes() {
            return new byte[] {(byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
        }
    }
}
