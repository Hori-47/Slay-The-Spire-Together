package io.spirecoop.transport;

import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerQueueDriver;
import io.spirecoop.core.ResumableActionAdapter;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Real TCP test of SchedulerRelay + SchedulerPeer + PlayerQueueDriver with a fake adapter (no game runtime). */
public final class SchedulerRelaySelfTest {
    private static final String SESSION = "0123456789abcdef0123456789abcdef";
    private static final String TOKEN = "fedcba9876543210fedcba9876543210";
    private static final String HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    public static void main(String[] args) throws Exception {
        testConcurrentPauseResumeAndReplay();
        System.out.println("SchedulerRelaySelfTest: PASS (real TCP host lifecycle relay, concurrent pause/resume, offline replay; no game runtime)");
    }

    private static void testConcurrentPauseResumeAndReplay() throws Exception {
        Path tempDir = Files.createTempDirectory("spirecoop-sched-relay-test-");
        final Path portFile = tempDir.resolve("port.txt");
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Void> relayFuture = pool.submit(new Callable<Void>() {
                @Override public Void call() throws Exception {
                    SchedulerRelay.run(portFile, SESSION, TOKEN, HASH, 1L, Arrays.asList("A", "B"));
                    return null;
                }
            });
            long deadline = System.currentTimeMillis() + 10000;
            while (!Files.exists(portFile) || Files.size(portFile) == 0) {
                if (System.currentTimeMillis() > deadline) { throw new AssertionError("Relay did not write port"); }
                Thread.sleep(20);
            }
            final int port = Integer.parseInt(new String(Files.readAllBytes(portFile), StandardCharsets.UTF_8).trim());
            Future<List<String>> peerA = pool.submit(runClient(port, "A", 1));
            Future<List<String>> peerB = pool.submit(runClient(port, "B", 3));
            List<String> hashesA = peerA.get(20, TimeUnit.SECONDS);
            List<String> hashesB = peerB.get(20, TimeUnit.SECONDS);
            relayFuture.get(10, TimeUnit.SECONDS);
            if (hashesA.size() != 5 || !hashesA.equals(hashesB)) {
                throw new AssertionError("Expected 5 matching committed boundary hashes: A=" + hashesA + " B=" + hashesB);
            }
            // Verify offline replay twice against the recorded scheduler-replay.frames journal.
            Path journal = tempDir.resolve("scheduler-replay.frames");
            for (int round = 0; round < 2; round++) {
                List<String> replayed = replayJournal(journal);
                if (!replayed.equals(hashesA)) {
                    throw new AssertionError("Offline replay diverged on round " + round);
                }
            }
        } finally {
            pool.shutdownNow();
            deleteQuietly(tempDir.resolve("port.txt"));
            deleteQuietly(tempDir.resolve("scheduler-replay.frames"));
            deleteQuietly(tempDir);
        }
    }

    private static Callable<List<String>> runClient(final int port, final String player, final int ticksPerAction) {
        return new Callable<List<String>>() {
            @Override public List<String> call() throws Exception {
                FakeAdapter adapter = new FakeAdapter(ticksPerAction);
                PlayerQueueDriver driver = new PlayerQueueDriver(SESSION, 1L, Arrays.asList("A", "B"), 256, 256, adapter);
                List<String> committed = new ArrayList<String>();
                Map<Long, PlayerActionQueues.Kind> boundaryKinds = new LinkedHashMap<Long, PlayerActionQueues.Kind>();
                long reportedAction = 0;
                boolean ready = false;
                boolean sentAPlay = false;
                boolean sentBPlay = false;
                boolean sentAChoice = false;
                boolean sentBKill = false;
                boolean sentDone = false;
                boolean doneReceived = false;
                long pausedActionId = 0;

                try (SchedulerPeer peer = new SchedulerPeer(port, SESSION, player, TOKEN, HASH)) {
                    long end = System.currentTimeMillis() + 15000;
                    while (!doneReceived) {
                        if (System.currentTimeMillis() > end) {
                            throw new AssertionError("Client " + player + " timed out");
                        }
                        SchedulerWire msg;
                        while ((msg = peer.poll()) != null) {
                            switch (msg.kind) {
                                case SchedulerWire.READY:
                                    if ("done".equals(msg.playerId)) {
                                        doneReceived = true;
                                    } else {
                                        ready = true;
                                    }
                                    break;
                                case SchedulerWire.EVENT:
                                    driver.submit(msg.event);
                                    if (msg.event.kind == PlayerActionQueues.Kind.PAUSE
                                            || msg.event.kind == PlayerActionQueues.Kind.COMPLETE
                                            || msg.event.kind == PlayerActionQueues.Kind.END_COMBAT) {
                                        boundaryKinds.put(msg.event.sequence, msg.event.kind);
                                    }
                                    if (msg.event.kind == PlayerActionQueues.Kind.PAUSE) {
                                        pausedActionId = msg.event.action;
                                    }
                                    break;
                                case SchedulerWire.COMMITTED:
                                    committed.add(msg.hash);
                                    if (boundaryKinds.get(msg.sequence) == PlayerActionQueues.Kind.END_COMBAT && !sentDone) {
                                        peer.send(SchedulerWire.ready(SESSION, player));
                                        sentDone = true;
                                    }
                                    break;
                                default:
                                    throw new AssertionError("Unexpected message kind: " + msg.kind);
                            }
                        }

                        if (ready && "A".equals(player) && !sentAPlay) {
                            peer.send(SchedulerWire.command(new Command(SESSION, "A", 1, "PLAY_CARD", "SURVIVOR".getBytes(StandardCharsets.UTF_8))));
                            sentAPlay = true;
                        }
                        // Once A is paused (1st committed boundary), B plays a card while A is suspended!
                        if (ready && "B".equals(player) && committed.size() >= 1 && !sentBPlay) {
                            peer.send(SchedulerWire.command(new Command(SESSION, "B", 1, "PLAY_CARD", "STRIKE".getBytes(StandardCharsets.UTF_8))));
                            sentBPlay = true;
                        }
                        // Once B completes (2nd committed boundary), A submits choice to resume!
                        if (ready && "A".equals(player) && committed.size() >= 2 && pausedActionId != 0 && !sentAChoice) {
                            peer.send(SchedulerWire.choice(new PlayerChoice(SESSION, "A", pausedActionId, 1, "SPARE".getBytes(StandardCharsets.UTF_8))));
                            sentAChoice = true;
                        }
                        // Once A completes (3rd committed boundary), B finishes combat!
                        if (ready && "B".equals(player) && committed.size() >= 3 && !sentBKill) {
                            peer.send(SchedulerWire.command(new Command(SESSION, "B", 2, "PLAY_CARD", "KILL".getBytes(StandardCharsets.UTF_8))));
                            sentBKill = true;
                        }

                        long before = driver.acceptedEvent();
                        driver.tick();
                        long after = driver.acceptedEvent();
                        if (after > before && boundaryKinds.containsKey(after)) {
                            String hash = Checksums.sha256(driver.canonicalBytes());
                            peer.send(SchedulerWire.checksum(SESSION, player, after, hash));
                            reportedAction = 0;
                        }
                        long active = driver.activeAction();
                        AsyncActionAdapter.Progress obs = driver.observation();
                        if (active != 0 && obs != null && reportedAction != active) {
                            if (obs.getStatus() == AsyncActionAdapter.Status.WAITING_CHOICE) {
                                peer.send(SchedulerWire.pauseReport(SESSION, player, active, obs.getChoiceId(), obs.getOwnerId()));
                                reportedAction = active;
                            } else if (obs.getStatus() == AsyncActionAdapter.Status.COMPLETE) {
                                peer.send(SchedulerWire.completeReport(SESSION, player, active, adapter.combatOver));
                                reportedAction = active;
                            }
                        }
                        Thread.sleep(2);
                    }
                }
                return committed;
            }
        };
    }

    private static List<String> replayJournal(Path journal) throws IOException {
        List<SchedulerWire> frames = new ArrayList<SchedulerWire>();
        try (InputStream in = Files.newInputStream(journal)) {
            while (true) {
                try {
                    frames.add(SchedulerWire.read(in));
                } catch (EOFException eof) {
                    break;
                }
            }
        }
        FakeAdapter adapter = new FakeAdapter(2);
        PlayerQueueDriver driver = new PlayerQueueDriver(SESSION, 1L, Arrays.asList("A", "B"), 256, 256, adapter);
        List<String> hashes = new ArrayList<String>();
        for (SchedulerWire frame : frames) {
            if (frame.kind == SchedulerWire.EVENT) {
                driver.submit(frame.event);
                while (driver.acceptedEvent() < frame.event.sequence) {
                    driver.tick();
                }
            } else if (frame.kind == SchedulerWire.COMMITTED) {
                String actual = Checksums.sha256(driver.canonicalBytes());
                if (!actual.equals(frame.hash)) {
                    throw new AssertionError("Replay hash mismatch at seq " + frame.sequence);
                }
                hashes.add(actual);
            }
        }
        return hashes;
    }

    private static void deleteQuietly(Path path) {
        try { Files.deleteIfExists(path); } catch (IOException ignored) { }
    }

    private static final class FakeAdapter implements ResumableActionAdapter {
        private final int ticksNeeded;
        private final TreeMap<Long, String> suspended = new TreeMap<Long, String>();
        private final List<String> log = new ArrayList<String>();
        private String activeOwner;
        private String activeCard;
        private boolean resumed;
        private int ticks;
        boolean combatOver;

        FakeAdapter(int ticksNeeded) { this.ticksNeeded = ticksNeeded; }

        @Override public void start(long actionId, Command command) {
            activeOwner = command.getPlayerId();
            activeCard = new String(command.getPayload(), StandardCharsets.UTF_8);
            resumed = false;
            ticks = 0;
        }

        @Override public AsyncActionAdapter.Progress poll() {
            if (++ticks < ticksNeeded) { return AsyncActionAdapter.Progress.running(); }
            if ("SURVIVOR".equals(activeCard) && !resumed) {
                return AsyncActionAdapter.Progress.waitingForChoice(activeOwner, 1);
            }
            if ("KILL".equals(activeCard)) { combatOver = true; }
            return AsyncActionAdapter.Progress.complete();
        }

        @Override public void suspend(long actionId) {
            suspended.put(actionId, activeOwner + ":" + activeCard);
        }

        @Override public void resume(long actionId, PlayerChoice choice) {
            String saved = suspended.remove(actionId);
            if (saved == null) { throw new IllegalStateException("Not suspended"); }
            String[] parts = saved.split(":");
            activeOwner = parts[0];
            activeCard = parts[1];
            resumed = true;
            ticks = 0;
            log.add("RESUME:" + actionId + ":" + new String(choice.getPayload(), StandardCharsets.UTF_8));
        }

        @Override public void finish(long actionId) {
            log.add("FINISH:" + actionId + ":" + activeOwner + ":" + activeCard);
        }

        @Override public void cancelAll() {
            log.add("CANCEL:" + suspended.size());
            suspended.clear();
        }

        @Override public byte[] canonicalBytes() {
            try {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                DataOutputStream out = new DataOutputStream(b);
                out.writeBoolean(combatOver);
                out.writeInt(suspended.size());
                for (Map.Entry<Long, String> e : suspended.entrySet()) {
                    out.writeLong(e.getKey());
                    out.writeUTF(e.getValue());
                }
                out.writeInt(log.size());
                for (String s : log) { out.writeUTF(s); }
                out.flush();
                return b.toByteArray();
            } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        }
    }
}
