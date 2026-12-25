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
        cardIntentBoundaries();
        potionIntentBoundaries();
        sequencingAndRetries();
        concurrentHostSubmission();
        replayAndDivergence();
        replicaRejectsMalformedStreams();
        failedSimulationCannotResume();
        handshakeChecks();
        asyncPumpLifecycle();
        asyncPumpEarlyChoices();
        asyncPumpFailures();
        System.out.println("CoreSelfTest passed: " + checks + " checks");
    }

    private static void potionIntentBoundaries() {
        byte[] encoded = new PotionUseInput(0, "enemy/1").encode();
        PotionUseInput decoded = PotionUseInput.decode(encoded);
        check(decoded.getSlot() == 0 && "enemy/1".equals(decoded.getTargetId()), "Targeted potion round-trip");
        PotionUseInput untargeted = PotionUseInput.decode(new PotionUseInput(2, "").encode());
        check(untargeted.getSlot() == 2 && untargeted.getTargetId().isEmpty(), "Untargeted potion round-trip");
        rejects(IllegalArgumentException.class, () -> new PotionUseInput(-1, ""));
        rejects(IllegalArgumentException.class, () -> new PotionUseInput(10, ""));
        for (int len = 0; len < encoded.length; len++) {
            final byte[] partial = Arrays.copyOf(encoded, len);
            rejects(IllegalArgumentException.class, () -> PotionUseInput.decode(partial));
        }
        rejects(IllegalArgumentException.class, () -> PotionUseInput.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        byte[] badVer = encoded.clone(); badVer[0] = 2;
        rejects(IllegalArgumentException.class, () -> PotionUseInput.decode(badVer));
    }

    private static void cardIntentBoundaries() {
        byte[] encoded = new CardPlayInput("B/generated/4/1", "enemy/1").encode();
        CardPlayInput decoded = CardPlayInput.decode(encoded);
        check(decoded.getCardId().equals("B/generated/4/1") && decoded.getTargetId().equals("enemy/1"), "Stable explicit target");
        check(CardPlayInput.decode(new CardPlayInput("A/defend", "").encode()).getTargetId().isEmpty(), "Untargeted card");
        for (int length=0; length<encoded.length; length++) {
            final byte[] partial=Arrays.copyOf(encoded,length);
            rejects(IllegalArgumentException.class, () -> CardPlayInput.decode(partial));
        }
        byte[] trailing=Arrays.copyOf(encoded,encoded.length+1);
        rejects(IllegalArgumentException.class, () -> CardPlayInput.decode(trailing));
        byte[] version=encoded.clone(); version[3]=2;
        rejects(IllegalArgumentException.class, () -> CardPlayInput.decode(version));
        byte[] invalid=encoded.clone(); invalid[8]=(byte)0xff;
        rejects(IllegalArgumentException.class, () -> CardPlayInput.decode(invalid));
        rejects(IllegalArgumentException.class, () -> new CardPlayInput("", "enemy/0"));
        rejects(IllegalArgumentException.class, () -> new CardPlayInput("A/strike", null));
        rejects(IllegalArgumentException.class, () -> CardPlayInput.decode(new byte[269]));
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

    private static void asyncPumpLifecycle() {
        FrameAdapter adapter = new FrameAdapter(null);
        ActionPump pump = new ActionPump("session", adapter, 2, 2);
        OrderedCommand first = new OrderedCommand(1, cmd("alice", 1, "CHOOSE", "0"));
        OrderedCommand second = new OrderedCommand(2, cmd("bob", 1, "ADD", "0"));
        check(adapter.calls == 0 && pump.getLastCompletedHash() == null, "Construction never touches game state");
        runOnWorker(() -> {
            pump.submit(first);
            pump.submit(second);
        });
        check(adapter.calls == 0, "Network submission never runs the adapter");
        check(pump.getAcceptedSequence() == 2 && pump.getCompletedSequence() == 0, "Accepted and completed order are separate");
        check(!pump.submit(first), "Queued action retry is idempotent");
        rejects(ProtocolException.class, () -> pump.submit(new OrderedCommand(1, cmd("alice", 1, "ADD", "9"))));
        pump.tick();
        check(adapter.starts == 1 && adapter.polls == 0 && adapter.snapshots == 0, "Starting yields before polling or hashing");
        runOnWorker(() -> rejects(ProtocolException.class, () -> pump.tick()));
        check(!pump.isFailed(), "Wrong-thread tick is rejected without entering the adapter");
        pump.tick();
        check(adapter.polls == 1 && pump.getCompletedSequence() == 0, "A running frame cannot complete an action");
        pump.tick();
        ActionPump.PendingChoice request = pump.getPendingChoice();
        check(request != null && request.getActionSequence() == 1 && request.getChoiceId() == 1
                && "alice".equals(request.getOwnerId()), "Waiting point identifies action, owner and choice");
        check(adapter.starts == 1 && adapter.snapshots == 0, "A pending choice blocks the next action and checksum");
        rejects(ProtocolException.class, () -> pump.submitChoice(new PlayerChoice("session", "bob", 1, 1, new byte[] {7})));
        rejects(ProtocolException.class, () -> pump.submitChoice(new PlayerChoice("session", "alice", 3, 1, new byte[] {7})));
        rejects(ProtocolException.class, () -> pump.submitChoice(new PlayerChoice("other", "alice", 1, 1, new byte[] {7})));
        PlayerChoice choice = new PlayerChoice("session", "alice", 1, 1, new byte[] {7});
        runOnWorker(() -> pump.submitChoice(choice));
        check(adapter.resolutions == 0, "Network choice submission cannot touch game UI or state");
        check(!pump.submitChoice(choice), "Buffered choice retry is idempotent");
        pump.tick();
        check(adapter.resolutions == 1 && adapter.snapshots == 0 && pump.getPendingChoice() == null,
                "Resolving a choice yields before completion/hash");
        pump.tick();
        check(pump.getCompletedSequence() == 1 && adapter.snapshots == 1 && adapter.starts == 1,
                "Only fully completed action captures one snapshot");
        check(pump.completionsAfter(0).size() == 1 && pump.completionsAfter(0).get(0).getOrderedCommand().equals(first),
                "Completion journal records the authoritative action");
        check(pump.getLastCompletedHash().equals(pump.completionsAfter(0).get(0).getStateHash()), "Last hash belongs to completed boundary");
        rejects(UnsupportedOperationException.class, () -> pump.completionsAfter(0).clear());
        check(!pump.submit(first) && !pump.submitChoice(choice), "Completed action and choice retries do not execute again");
        rejects(ProtocolException.class, () -> pump.submitChoice(new PlayerChoice("session", "alice", 1, 1, new byte[] {8})));
        rejects(ProtocolException.class, () -> pump.submitChoice(new PlayerChoice("session", "alice", 1, 2, new byte[] {7})));
        pump.tick();
        check(adapter.starts == 2 && pump.getCompletedSequence() == 1, "Next command starts on a later tick");
        pump.tick(); pump.tick();
        check(pump.getCompletedSequence() == 2 && adapter.snapshots == 2 && pump.completionsAfter(1).size() == 1,
                "Second completion remains ordered and separately observable");
        rejects(ProtocolException.class, () -> pump.submit(new OrderedCommand(3, cmd("alice", 2, "ADD", "0"))));
        rejects(IllegalArgumentException.class, () -> pump.completionsAfter(3));
    }

    private static void asyncPumpEarlyChoices() {
        final int[] applied = new int[1];
        final int[] snapshots = new int[1];
        AsyncActionAdapter adapter = new AsyncActionAdapter() {
            public void start(OrderedCommand command) { }
            public Progress poll() {
                return applied[0] < 2 ? Progress.waitingForChoice(applied[0] == 0 ? "alice" : "bob", applied[0] + 1)
                        : Progress.complete();
            }
            public void resolveChoice(PlayerChoice choice) { applied[0]++; }
            public byte[] canonicalBytes() { snapshots[0]++; return new byte[] {(byte) applied[0]}; }
        };
        ActionPump pump = new ActionPump("session", adapter);
        pump.submit(new OrderedCommand(1, cmd("alice", 1, "CHOOSE", "0")));
        // Remote execution can outrun the local frame loop; neither result executes early.
        pump.submitChoice(new PlayerChoice("session", "bob", 1, 2, new byte[] {8}));
        pump.submitChoice(new PlayerChoice("session", "alice", 1, 1, new byte[] {7}));
        check(applied[0] == 0 && snapshots[0] == 0, "Early choices only enter the buffer");
        pump.tick(); pump.tick();
        check(applied[0] == 1 && snapshots[0] == 0, "Only the currently requested choice is applied");
        pump.tick();
        check(applied[0] == 2 && snapshots[0] == 0, "A second owner's choice matches its own waiting ID");
        pump.tick();
        check(pump.getCompletedSequence() == 1 && snapshots[0] == 1, "Buffered choices finish before checksum");

        ActionPump wrongOwner = new ActionPump("session", new FrameAdapter(null));
        wrongOwner.submit(new OrderedCommand(1, cmd("alice", 1, "CHOOSE", "0")));
        wrongOwner.submitChoice(new PlayerChoice("session", "bob", 1, 1, new byte[] {7}));
        wrongOwner.tick(); wrongOwner.tick();
        rejects(ProtocolException.class, () -> wrongOwner.tick());
        check(wrongOwner.isFailed() && wrongOwner.getCompletedSequence() == 0, "Early wrong-owner result fails before resolution");

        FrameAdapter onlyOneChoice = new FrameAdapter(null);
        ActionPump wrongChoice = new ActionPump("session", onlyOneChoice);
        wrongChoice.submit(new OrderedCommand(1, cmd("alice", 1, "CHOOSE", "0")));
        wrongChoice.submitChoice(new PlayerChoice("session", "alice", 1, 2, new byte[] {9}));
        wrongChoice.tick(); wrongChoice.tick(); wrongChoice.tick();
        check(onlyOneChoice.resolutions == 0 && wrongChoice.getPendingChoice().getChoiceId() == 1,
                "A different buffered choice ID cannot resume the current choice");
        wrongChoice.submitChoice(new PlayerChoice("session", "alice", 1, 1, new byte[] {7}));
        wrongChoice.tick();
        rejects(ProtocolException.class, () -> wrongChoice.tick());
        check(wrongChoice.isFailed() && onlyOneChoice.snapshots == 0, "Unused confirmed choice at completion is not silently discarded");
    }

    private static void asyncPumpFailures() {
        for (String phase : Arrays.asList("START", "POLL", "CHOICE", "SNAPSHOT")) {
            FrameAdapter adapter = new FrameAdapter(phase);
            ActionPump pump = new ActionPump("session", adapter);
            OrderedCommand first = new OrderedCommand(1, cmd("alice", 1, "CHOOSE", "0"));
            pump.submit(first);
            if ("START".equals(phase)) {
                rejects(ProtocolException.class, () -> pump.tick());
            } else {
                pump.tick();
                if ("POLL".equals(phase)) {
                    rejects(ProtocolException.class, () -> pump.tick());
                } else {
                    pump.tick(); pump.tick();
                    pump.submitChoice(new PlayerChoice("session", "alice", 1, 1, new byte[] {7}));
                    if ("CHOICE".equals(phase)) {
                        rejects(ProtocolException.class, () -> pump.tick());
                    } else {
                        pump.tick();
                        rejects(ProtocolException.class, () -> pump.tick());
                    }
                }
            }
            check(pump.isFailed() && pump.getAcceptedSequence() == 1 && pump.getCompletedSequence() == 0
                    && pump.getLastCompletedHash() == null, "Failure in " + phase + " never publishes a completion");
            int calls = adapter.calls;
            rejects(ProtocolException.class, () -> pump.tick());
            rejects(ProtocolException.class, () -> pump.submit(first));
            check(adapter.calls == calls, "Failed pump never invokes adapter again");
        }
    }

    private static void runOnWorker(Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
        Thread worker = new Thread(() -> {
            try { action.run(); }
            catch (Throwable error) { failure.set(error); }
        }, "core-network-thread-test");
        worker.setDaemon(true);
        worker.start();
        try { worker.join(5000); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
        if (worker.isAlive()) { throw new AssertionError("Worker did not finish"); }
        if (failure.get() != null) { throw new AssertionError("Worker operation failed", failure.get()); }
    }

    private static final class FrameAdapter implements AsyncActionAdapter {
        private final String failAt;
        private int calls, starts, polls, resolutions, snapshots, phase, value;
        private boolean resolved;
        private OrderedCommand current;
        private FrameAdapter(String failAt) { this.failAt = failAt; }
        public void start(OrderedCommand command) {
            calls++; starts++; current = command; phase = 0; resolved = false; value++;
            if ("START".equals(failAt)) { throw new IllegalStateException("Partial start failure"); }
        }
        public Progress poll() {
            calls++; polls++;
            if ("POLL".equals(failAt)) { throw new IllegalStateException("Poll failure"); }
            if (phase++ == 0) { return Progress.running(); }
            if ("CHOOSE".equals(current.getCommand().getType()) && !resolved) {
                return Progress.waitingForChoice(current.getCommand().getPlayerId(), 1);
            }
            return Progress.complete();
        }
        public void resolveChoice(PlayerChoice choice) {
            calls++; resolutions++;
            if (choice.getPayload().length != 1) { throw new IllegalArgumentException("Expected one chosen value"); }
            value += choice.getPayload()[0]; resolved = true;
            if ("CHOICE".equals(failAt)) { throw new IllegalStateException("Partial choice failure"); }
        }
        public byte[] canonicalBytes() {
            calls++; snapshots++;
            if ("SNAPSHOT".equals(failAt)) { throw new IllegalStateException("Snapshot failure"); }
            return new byte[] {(byte) value};
        }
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
