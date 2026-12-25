package io.spirecoop.transport;

import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.Command;
import io.spirecoop.core.CoopRunState;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerQueueDriver;
import io.spirecoop.core.ResumableActionAdapter;
import io.spirecoop.core.RunEvent;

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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Real TCP test of RunRelay + RunPeer across a full 5-floor cooperative run
 * (Lobby -> Floor 1 Combat -> Rewards -> Floor 2 Rest -> Floor 3 Treasure ->
 * Floor 4 Combat -> Floor 5 Boss -> RUN_VICTORY) + 2x unified offline replay (fake combat adapter).
 */
public final class RunRelaySelfTest {
    private static final String SESSION = "11223344556677889900aabbccddeeff";
    private static final String TOKEN = "ffeeddccbbaa00998877665544332211";
    private static final String HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    public static void main(String[] args) throws Exception {
        Path tempDir = Files.createTempDirectory("spirecoop-run-relay-test-");
        final Path portFile = tempDir.resolve("port.txt");
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Void> relay = pool.submit(new Callable<Void>() {
                @Override public Void call() throws Exception {
                    RunRelay.run(portFile, SESSION, TOKEN, HASH, 20261225L, Arrays.asList("A", "B"));
                    return null;
                }
            });
            long deadline = System.currentTimeMillis() + 10000;
            while (!Files.exists(portFile) || Files.size(portFile) == 0) {
                if (System.currentTimeMillis() > deadline) { throw new AssertionError("RunRelay did not start"); }
                Thread.sleep(20);
            }
            int port = Integer.parseInt(new String(Files.readAllBytes(portFile), StandardCharsets.UTF_8).trim());
            Future<List<String>> peerA = pool.submit(runPeer(port, "A", 1));
            Future<List<String>> peerB = pool.submit(runPeer(port, "B", 2));
            List<String> hashesA = peerA.get(25, TimeUnit.SECONDS);
            List<String> hashesB = peerB.get(25, TimeUnit.SECONDS);
            relay.get(10, TimeUnit.SECONDS);
            if (hashesA.size() < 10 || !hashesA.equals(hashesB)) {
                throw new AssertionError("Peer run+combat hashes diverged: A=" + hashesA.size() + " B=" + hashesB.size());
            }
            Path journal = tempDir.resolve("run-replay.frames");
            for (int r = 0; r < 2; r++) {
                List<String> replayed = replayRunJournal(journal);
                if (!replayed.equals(hashesA)) {
                    throw new AssertionError("Unified run replay diverged on round " + r);
                }
            }
            System.out.println("RunRelaySelfTest: PASS (real TCP 5-floor co-op run + 3 combats + 2x unified replay; " + hashesA.size() + " committed hashes; no game runtime)");
            testDisconnectReconnectCatchup();
        } finally {
            pool.shutdownNow();
            try { Files.deleteIfExists(tempDir.resolve("port.txt")); } catch (IOException ignored) { }
            try { Files.deleteIfExists(tempDir.resolve("run-replay.frames")); } catch (IOException ignored) { }
            try { Files.deleteIfExists(tempDir); } catch (IOException ignored) { }
        }
    }

    private static void testDisconnectReconnectCatchup() throws Exception {
        Path dir = Files.createTempDirectory("spirecoop-reconnect-test-");
        final Path portFile = dir.resolve("port.txt");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<Void> relay = pool.submit(new Callable<Void>() {
                @Override public Void call() throws Exception {
                    RunRelay.run(portFile, "127.0.0.1", 0, SESSION, TOKEN, HASH, 20261225L,
                            Arrays.asList("A", "B"), 1, CoopRunState.MapMode.COMPACT, "", "", true);
                    return null;
                }
            });
            long deadline = System.currentTimeMillis() + 10000;
            while (!Files.exists(portFile) || Files.size(portFile) == 0) {
                if (System.currentTimeMillis() > deadline) { throw new AssertionError("Reconnect RunRelay did not start"); }
                Thread.sleep(20);
            }
            int port = Integer.parseInt(new String(Files.readAllBytes(portFile), StandardCharsets.UTF_8).trim());
            Future<List<String>> peerA = pool.submit(runPeer(port, "A", 1, false));
            Future<List<String>> peerB1 = pool.submit(runPeer(port, "B", 2, true));
            peerB1.get(15, TimeUnit.SECONDS);
            Thread.sleep(150);
            Future<List<String>> peerB2 = pool.submit(runPeer(port, "B", 2, false));
            List<String> hashesA = peerA.get(25, TimeUnit.SECONDS);
            List<String> hashesB2 = peerB2.get(25, TimeUnit.SECONDS);
            relay.get(10, TimeUnit.SECONDS);
            if (!hashesA.equals(hashesB2)) {
                throw new AssertionError("Reconnected peer hashes diverged: A=" + hashesA.size() + " B2=" + hashesB2.size());
            }
            System.out.println("RunRelaySelfTest (Reconnect Catch-up): PASS (peer B dropped after Floor 1, reconnected with fresh state, caught up via journal & finished RUN_VICTORY with " + hashesA.size() + " identical hashes)");
        } finally {
            pool.shutdownNow();
            try { Files.deleteIfExists(dir.resolve("port.txt")); } catch (IOException ignored) { }
            try { Files.deleteIfExists(dir.resolve("run-replay.frames")); } catch (IOException ignored) { }
            try { Files.deleteIfExists(dir); } catch (IOException ignored) { }
        }
    }

    private static Callable<List<String>> runPeer(final int port, final String player, final int ticks) {
        return runPeer(port, player, ticks, false);
    }

    private static Callable<List<String>> runPeer(final int port, final String player, final int ticks, final boolean dropAfterFloor1) {
        return new Callable<List<String>>() {
            @Override public List<String> call() throws Exception {
                CoopRunState run = new CoopRunState(SESSION, Arrays.asList("A", "B"));
                List<String> committed = new ArrayList<String>();
                boolean ready = false, done = false, sentFinal = false, inCatchup = false;
                long lastUncommittedRunSeq = 0;
                boolean lobbySent = false;
                int lastMapFloor = -1, lastRoomFloor = -1;
                long activeCombatId = 0, clientCmdSeq = 0, reportedAction = 0;
                boolean combatCmdSent = false, combatResultSent = false;
                FakeCombatAdapter adapter = null;
                PlayerQueueDriver driver = null;
                Map<Long, PlayerActionQueues.Kind> combatBoundaries = new LinkedHashMap<Long, PlayerActionQueues.Kind>();

                try (RunPeer peer = new RunPeer(port, SESSION, player, TOKEN, HASH)) {
                    long end = System.currentTimeMillis() + 20000;
                    while (!done) {
                        if (System.currentTimeMillis() > end) { throw new AssertionError("RunPeer " + player + " timed out at phase=" + run.phase()); }
                        RunWire msg;
                        while ((msg = peer.poll()) != null) {
                            switch (msg.kind) {
                                case RunWire.CATCHUP_BEGIN:
                                    inCatchup = true;
                                    break;
                                case RunWire.CATCHUP_END:
                                    inCatchup = false;
                                    if (lastUncommittedRunSeq > 0) {
                                        peer.send(RunWire.runChecksum(SESSION, player, lastUncommittedRunSeq, Checksums.sha256(run.canonicalBytes())));
                                        lastUncommittedRunSeq = 0;
                                    }
                                    break;
                                case RunWire.READY:
                                    if ("done".equals(msg.playerId)) { done = true; } else { ready = true; }
                                    break;
                                case RunWire.RUN_EVENT: {
                                    CoopRunState.Phase prev = run.phase();
                                    run.apply(msg.runEvent);
                                    boolean needsChecksum = msg.runEvent.kind == RunEvent.Kind.START_RUN
                                            || msg.runEvent.kind == RunEvent.Kind.MAP_TRAVEL
                                            || msg.runEvent.kind == RunEvent.Kind.COMBAT_RESULT
                                            || (prev != CoopRunState.Phase.MAP_SELECT && run.phase() == CoopRunState.Phase.MAP_SELECT);
                                    if (needsChecksum) {
                                        if (inCatchup) {
                                            lastUncommittedRunSeq = msg.runEvent.sequence;
                                        } else {
                                            peer.send(RunWire.runChecksum(SESSION, player, msg.runEvent.sequence, Checksums.sha256(run.canonicalBytes())));
                                        }
                                    }
                                    if (msg.runEvent.kind == RunEvent.Kind.MAP_TRAVEL && run.phase() == CoopRunState.Phase.COMBAT) {
                                        activeCombatId = run.combatCounter();
                                        adapter = new FakeCombatAdapter(ticks, activeCombatId);
                                        driver = new PlayerQueueDriver(SESSION, activeCombatId, Arrays.asList("A", "B"), 256, 256, adapter);
                                        combatBoundaries.clear();
                                        clientCmdSeq = 0; reportedAction = 0; combatCmdSent = false; combatResultSent = false;
                                    }
                                    break;
                                }
                                case RunWire.RUN_COMMITTED:
                                    if (lastUncommittedRunSeq == msg.sequence) { lastUncommittedRunSeq = 0; }
                                    committed.add("R:" + msg.sequence + ":" + msg.hash);
                                    if (dropAfterFloor1 && run.phase() == CoopRunState.Phase.MAP_SELECT && run.floor() == 1) {
                                        return committed;
                                    }
                                    if (!inCatchup && run.phase() == CoopRunState.Phase.RUN_VICTORY && !sentFinal) {
                                        peer.send(RunWire.ready(SESSION, player));
                                        sentFinal = true;
                                    }
                                    break;
                                case RunWire.COMBAT_EVENT:
                                    driver.submit(msg.combatEvent);
                                    if (inCatchup) {
                                        while (driver.acceptedEvent() < msg.combatEvent.sequence) { driver.tick(); }
                                    }
                                    if (msg.combatEvent.kind == PlayerActionQueues.Kind.PAUSE
                                            || msg.combatEvent.kind == PlayerActionQueues.Kind.COMPLETE
                                            || msg.combatEvent.kind == PlayerActionQueues.Kind.END_COMBAT) {
                                        combatBoundaries.put(msg.combatEvent.sequence, msg.combatEvent.kind);
                                    }
                                    break;
                                case RunWire.COMBAT_COMMITTED:
                                    committed.add("C" + msg.combatId + ":" + msg.sequence + ":" + msg.hash);
                                    if (!inCatchup && combatBoundaries.get(msg.sequence) == PlayerActionQueues.Kind.END_COMBAT && !combatResultSent) {
                                        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
                                        hp.put("A", Math.max(1, run.player("A").currentHp - 4));
                                        hp.put("B", Math.max(1, run.player("B").currentHp - 3));
                                        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
                                        pots.put("A", new ArrayList<String>(run.player("A").potions));
                                        pots.put("B", new ArrayList<String>(run.player("B").potions));
                                        peer.send(RunWire.combatResultReport(SESSION, player,
                                                RunEvent.combatResult(1L, activeCombatId, true, msg.hash, hp, pots)));
                                        combatResultSent = true;
                                    }
                                    break;
                                default:
                                    throw new AssertionError("Unexpected wire kind: " + msg.kind);
                            }
                        }

                        if (ready && !inCatchup && !sentFinal) {
                            if (run.phase() == CoopRunState.Phase.LOBBY && !lobbySent) {
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.selectCharacter(1, player, "A".equals(player) ? "IRONCLAD" : "THE_SILENT")));
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.lobbyReady(1, player, true)));
                                lobbySent = true;
                            } else if (run.phase() == CoopRunState.Phase.MAP_SELECT && lastMapFloor != run.floor()) {
                                String target = run.floor() == 0 ? "f1-monster"
                                        : run.floor() == 1 ? "f2-rest"
                                        : run.floor() == 2 ? "f3-treasure"
                                        : run.floor() == 3 ? "f4-monster" : "f5-boss";
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.mapVote(1, player, target)));
                                lastMapFloor = run.floor();
                            } else if (run.phase() == CoopRunState.Phase.REWARDS && lastRoomFloor != run.floor()) {
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.claimGold(1, player)));
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.claimCard(1, player, 0)));
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.leaveRoom(1, player)));
                                lastRoomFloor = run.floor();
                            } else if (run.phase() == CoopRunState.Phase.REST && lastRoomFloor != run.floor()) {
                                if ("A".equals(player)) {
                                    peer.send(RunWire.runPropose(SESSION, player, RunEvent.restAction(1, player, "SMITH", "A/deck/9")));
                                } else {
                                    peer.send(RunWire.runPropose(SESSION, player, RunEvent.restAction(1, player, "HEAL", "")));
                                }
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.leaveRoom(1, player)));
                                lastRoomFloor = run.floor();
                            } else if (run.phase() == CoopRunState.Phase.TREASURE && lastRoomFloor != run.floor()) {
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.claimTreasure(1, player)));
                                peer.send(RunWire.runPropose(SESSION, player, RunEvent.leaveRoom(1, player)));
                                lastRoomFloor = run.floor();
                            } else if (run.phase() == CoopRunState.Phase.COMBAT && driver != null) {
                                if ("A".equals(player) && !combatCmdSent) {
                                    peer.send(RunWire.combatCommand(new Command(SESSION, "A", ++clientCmdSeq, "KILL", new byte[0])));
                                    combatCmdSent = true;
                                }
                                long before = driver.acceptedEvent();
                                driver.tick();
                                long after = driver.acceptedEvent();
                                if (after > before && combatBoundaries.containsKey(after)) {
                                    peer.send(RunWire.combatChecksum(SESSION, player, activeCombatId, after, Checksums.sha256(driver.canonicalBytes())));
                                    reportedAction = 0;
                                }
                                long act = driver.activeAction();
                                AsyncActionAdapter.Progress obs = driver.observation();
                                if (act != 0 && obs != null && reportedAction != act && obs.getStatus() == AsyncActionAdapter.Status.COMPLETE) {
                                    peer.send(RunWire.combatCompleteReport(SESSION, player, activeCombatId, act, true));
                                    reportedAction = act;
                                }
                            }
                        }
                        Thread.sleep(2);
                    }
                }
                if (run.phase() != CoopRunState.Phase.RUN_VICTORY || run.player("A").masterDeck.size() != 12
                        || run.player("A").masterDeck.get(9).upgrades != 1 || run.player("A").relics.size() != 2) {
                    throw new AssertionError("Unexpected final run profile state");
                }
                return committed;
            }
        };
    }

    private static List<String> replayRunJournal(Path journal) throws IOException {
        List<RunWire> frames = new ArrayList<RunWire>();
        try (InputStream in = Files.newInputStream(journal)) {
            while (true) {
                try { frames.add(RunWire.read(in)); }
                catch (EOFException eof) { break; }
            }
        }
        CoopRunState run = new CoopRunState(SESSION, Arrays.asList("A", "B"));
        PlayerQueueDriver driver = null;
        List<String> hashes = new ArrayList<String>();
        for (RunWire f : frames) {
            if (f.kind == RunWire.RUN_EVENT) {
                run.apply(f.runEvent);
                if (f.runEvent.kind == RunEvent.Kind.MAP_TRAVEL && run.phase() == CoopRunState.Phase.COMBAT) {
                    driver = new PlayerQueueDriver(SESSION, run.combatCounter(), Arrays.asList("A", "B"), 256, 256,
                            new FakeCombatAdapter(1, run.combatCounter()));
                }
            } else if (f.kind == RunWire.RUN_COMMITTED) {
                String actual = Checksums.sha256(run.canonicalBytes());
                if (!actual.equals(f.hash)) { throw new AssertionError("Run replay hash mismatch at seq " + f.sequence); }
                hashes.add("R:" + f.sequence + ":" + actual);
            } else if (f.kind == RunWire.COMBAT_EVENT) {
                driver.submit(f.combatEvent);
                while (driver.acceptedEvent() < f.combatEvent.sequence) { driver.tick(); }
            } else if (f.kind == RunWire.COMBAT_COMMITTED) {
                String actual = Checksums.sha256(driver.canonicalBytes());
                if (!actual.equals(f.hash)) { throw new AssertionError("Combat replay hash mismatch"); }
                hashes.add("C" + f.combatId + ":" + f.sequence + ":" + actual);
            }
        }
        return hashes;
    }

    private static final class FakeCombatAdapter implements ResumableActionAdapter {
        private final int ticksNeeded;
        private final long combatId;
        private int ticks, doneCount;
        FakeCombatAdapter(int ticksNeeded, long combatId) { this.ticksNeeded = ticksNeeded; this.combatId = combatId; }
        @Override public void start(long actionId, Command command) { ticks = 0; }
        @Override public AsyncActionAdapter.Progress poll() {
            return ++ticks >= ticksNeeded ? AsyncActionAdapter.Progress.complete() : AsyncActionAdapter.Progress.running();
        }
        @Override public void suspend(long actionId) { }
        @Override public void resume(long actionId, PlayerChoice choice) { }
        @Override public void finish(long actionId) { doneCount++; }
        @Override public void cancelAll() { }
        @Override public byte[] canonicalBytes() {
            try {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                DataOutputStream out = new DataOutputStream(b);
                out.writeLong(combatId); out.writeInt(doneCount); out.flush();
                return b.toByteArray();
            } catch (IOException e) { throw new IllegalStateException(e); }
        }
    }
}
