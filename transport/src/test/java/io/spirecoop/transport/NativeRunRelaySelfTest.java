package io.spirecoop.transport;

import io.spirecoop.core.Checksums;
import io.spirecoop.core.CombatStateSynchronizer;
import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerRngSet;
import io.spirecoop.core.PlayerSyncSnapshot;
import io.spirecoop.core.RunRngSet;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Real loopback TCP self-test for {@link NativeRunRelay} + {@link RunWire} v5:
 * verifies native map voting consensus, room readiness broadcasts, out-of-order
 * {@code SYNC_PLAYER_DATA} + Host-gated {@code SYNC_RNG} barrier across 2 live TCP peers,
 * embedded multi-queue combat commands/checksums, and continuous 2-epoch RunRngSet progression.
 */
public final class NativeRunRelaySelfTest {
    private static PlayerSyncSnapshot makeSnapshot(String pid, String cls, int hp, int gold,
                                                   boolean keys, PlayerRngSet rng) {
        return new PlayerSyncSnapshot(
                pid, cls, hp, 80, gold, 0, 3, 5, 3, 75,
                keys, keys, keys,
                Arrays.asList(new PlayerSyncSnapshot.CardEntry("Strike_R", 0, 0),
                        new PlayerSyncSnapshot.CardEntry("Bash", 1, 0)),
                Arrays.asList(new PlayerSyncSnapshot.RelicEntry("Burning Blood", -1)),
                Arrays.asList("Fire Potion", "Potion Slot", "Potion Slot"),
                rng
        );
    }

    private static RunWire pollWait(RunPeer peer) throws Exception {
        long deadline = System.currentTimeMillis() + 10000L;
        while (System.currentTimeMillis() < deadline) {
            RunWire m = peer.poll();
            if (m != null) { return m; }
            Thread.sleep(5);
        }
        throw new AssertionError("Timed out waiting for RunWire frame");
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("spirecoop-native-relay-test");
        final Path portFile = tmp.resolve("port.txt");
        final String session = "native-s1";
        final String token = "tok-native";
        final String hash = Checksums.sha256("native-content".getBytes(StandardCharsets.UTF_8));
        final List<String> roster = Arrays.asList("A", "B");

        ExecutorService exec = Executors.newFixedThreadPool(3);
        try {
            Future<Void> relayFuture = exec.submit(new Callable<Void>() {
                @Override public Void call() throws Exception {
                    NativeRunRelay.run(portFile, "127.0.0.1", 0, session, token, hash, roster, false);
                    return null;
                }
            });

            long dl = System.currentTimeMillis() + 10000L;
            while (!Files.exists(portFile) || Files.size(portFile) == 0) {
                if (System.currentTimeMillis() > dl) { throw new AssertionError("Relay did not write port"); }
                Thread.sleep(10);
            }
            int port = Integer.parseInt(new String(Files.readAllBytes(portFile), StandardCharsets.UTF_8).trim());

            try (RunPeer peerA = new RunPeer("127.0.0.1", port, session, "A", token, hash);
                 RunPeer peerB = new RunPeer("127.0.0.1", port, session, "B", token, hash)) {

                RunWire rA = pollWait(peerA);
                RunWire rB = pollWait(peerB);
                if (rA.kind != RunWire.READY || rB.kind != RunWire.READY) {
                    throw new AssertionError("Expected READY after handshake");
                }

                // 1. Native map vote consensus (A votes (2,0), B votes (4,0) -> Host tie-break picks (2,0)!)
                peerA.send(RunWire.nativeMapVote(session, "A", 1, 1, 2, 0, false));
                peerB.send(RunWire.nativeMapVote(session, "B", 1, 1, 4, 0, false));
                RunWire commitA = waitForKind(peerA, RunWire.NATIVE_MAP_COMMIT);
                RunWire commitB = waitForKind(peerB, RunWire.NATIVE_MAP_COMMIT);
                if (commitA.mapX() != 2 || commitA.mapY() != 0 || commitB.mapX() != 2 || commitB.mapY() != 0) {
                    throw new AssertionError("Map consensus tie-break failed");
                }

                // 2. CombatStateSynchronizer Epoch 1 over real TCP (Client B sends first, Host sends second)
                CombatStateSynchronizer syncA = new CombatStateSynchronizer(session, roster, "A", true);
                CombatStateSynchronizer syncB = new CombatStateSynchronizer(session, roster, "B", false);
                RunRngSet hostRng1 = RunRngSet.initial(7777L).withCombatCounters(2, 5, 3, 1, 0, 0);
                PlayerSyncSnapshot snapA1 = makeSnapshot("A", "IRONCLAD", 75, 120, false, PlayerRngSet.initial(7777L, "A"));
                PlayerSyncSnapshot snapB1 = makeSnapshot("B", "THE_SILENT", 62, 150, true, PlayerRngSet.initial(7777L, "B"));

                CombatStateSynchronizer.SyncEmission bEmit1 = syncB.startSync(snapB1, null);
                peerB.send(RunWire.syncPlayerData(session, "B", bEmit1.epoch, bEmit1.playerDataToSend.toBytes()));
                // Host receives B's SyncPlayerData BEFORE calling startSync
                RunWire hGotB = waitForKind(peerA, RunWire.SYNC_PLAYER_DATA);
                syncA.onSyncPlayerDataReceived(hGotB.sequence, PlayerSyncSnapshot.fromBytes(hGotB.rawBytes));

                // Host calls startSync -> immediately has both players, emits SyncPlayerData + SyncRng!
                CombatStateSynchronizer.SyncEmission aEmit1 = syncA.startSync(snapA1, hostRng1);
                peerA.send(RunWire.syncPlayerData(session, "A", aEmit1.epoch, aEmit1.playerDataToSend.toBytes()));
                peerA.send(RunWire.syncRng(session, "A", aEmit1.epoch, aEmit1.hostRngToBroadcast.toBytes()));

                // Drain sync frames on both peers until both synchronizers complete
                CombatStateSynchronizer.SyncedCombatSetup setupA1 = driveSync(peerA, syncA);
                CombatStateSynchronizer.SyncedCombatSetup setupB1 = driveSync(peerB, syncB);
                if (!setupA1.syncHash.equals(setupB1.syncHash) || setupA1.epoch != 1) {
                    throw new AssertionError("Epoch 1 sync hash mismatch over TCP");
                }
                if (setupA1.allPlayersHaveAllKeys()) {
                    throw new AssertionError("Act 4 keys should be false when A lacks keys");
                }

                // 3. Embedded multi-queue combat command + complete + checksum -> END_COMBAT
                Command cmd = new Command(session, "A", 1L, "END_TURN", new byte[0]);
                peerA.send(RunWire.combatCommand(cmd));
                RunWire enqA = waitForKind(peerA, RunWire.COMBAT_EVENT);
                RunWire enqB = waitForKind(peerB, RunWire.COMBAT_EVENT);
                RunWire begA = waitForKind(peerA, RunWire.COMBAT_EVENT);
                RunWire begB = waitForKind(peerB, RunWire.COMBAT_EVENT);
                if (enqA.combatEvent.kind != PlayerActionQueues.Kind.ENQUEUE || begA.combatEvent.kind != PlayerActionQueues.Kind.BEGIN
                        || enqB.combatEvent.action != enqA.combatEvent.action || begB.combatEvent.action != begA.combatEvent.action) {
                    throw new AssertionError("Unexpected combat scheduling sequence");
                }
                peerA.send(RunWire.combatCompleteReport(session, "A", 1L, begA.combatEvent.action, true));
                peerB.send(RunWire.combatCompleteReport(session, "B", 1L, begB.combatEvent.action, true));
                RunWire compA = waitForKind(peerA, RunWire.COMBAT_EVENT);
                RunWire compB = waitForKind(peerB, RunWire.COMBAT_EVENT);
                String cHash = Checksums.sha256("combat-1-done".getBytes(StandardCharsets.UTF_8));
                peerA.send(RunWire.combatChecksum(session, "A", 1L, compA.combatEvent.sequence, cHash));
                peerB.send(RunWire.combatChecksum(session, "B", 1L, compB.combatEvent.sequence, cHash));
                waitForKind(peerA, RunWire.COMBAT_COMMITTED);
                waitForKind(peerB, RunWire.COMBAT_COMMITTED);
                RunWire endA = waitForKind(peerA, RunWire.COMBAT_EVENT);
                RunWire endB = waitForKind(peerB, RunWire.COMBAT_EVENT);
                peerA.send(RunWire.combatChecksum(session, "A", 1L, endA.combatEvent.sequence, cHash));
                peerB.send(RunWire.combatChecksum(session, "B", 1L, endB.combatEvent.sequence, cHash));
                waitForKind(peerA, RunWire.COMBAT_COMMITTED);
                waitForKind(peerB, RunWire.COMBAT_COMMITTED);

                // 4. Native room ready broadcast + Epoch 2 continuous RNG & all-keys unlock
                peerA.send(RunWire.nativeRoomReady(session, "A", 1L, true));
                peerB.send(RunWire.nativeRoomReady(session, "B", 1L, true));
                waitForKind(peerA, RunWire.NATIVE_ROOM_READY);
                waitForKind(peerB, RunWire.NATIVE_ROOM_READY);

                RunRngSet hostRng2 = hostRng1.withCombatCounters(4, 13, 7, 5, 2, 1);
                PlayerSyncSnapshot snapA2 = makeSnapshot("A", "IRONCLAD", 70, 180, true,
                        PlayerRngSet.initial(7777L, "A").withCounters(6, 2, 3, 1, 0, 1, 0, 4, 10));
                PlayerSyncSnapshot snapB2 = makeSnapshot("B", "THE_SILENT", 58, 195, true,
                        PlayerRngSet.initial(7777L, "B").withCounters(5, 1, 0, 2, 1, 0, 0, 5, 0));

                // Host starts Epoch 2 BEFORE Client B -> Relay holds SYNC_RNG until B's SYNC_PLAYER_DATA arrives!
                CombatStateSynchronizer.SyncEmission aEmit2 = syncA.startSync(snapA2, hostRng2);
                peerA.send(RunWire.syncPlayerData(session, "A", aEmit2.epoch, aEmit2.playerDataToSend.toBytes()));
                CombatStateSynchronizer.SyncEmission bEmit2 = syncB.startSync(snapB2, null);
                peerB.send(RunWire.syncPlayerData(session, "B", bEmit2.epoch, bEmit2.playerDataToSend.toBytes()));

                CombatStateSynchronizer.SyncedCombatSetup setupA2 = driveSyncWithHostRelease(peerA, syncA, session);
                CombatStateSynchronizer.SyncedCombatSetup setupB2 = driveSync(peerB, syncB);
                if (!setupA2.syncHash.equals(setupB2.syncHash) || setupA2.epoch != 2 || !setupA2.allPlayersHaveAllKeys()
                        || setupA2.runRng.ai().counter() != 13) {
                    throw new AssertionError("Epoch 2 continuous sync / all-keys check failed");
                }

                // Clean shutdown
                peerA.send(RunWire.ready(session, "A"));
                peerB.send(RunWire.ready(session, "B"));
                waitForKind(peerA, RunWire.READY);
                waitForKind(peerB, RunWire.READY);
            }

            relayFuture.get();
            Path journal = tmp.resolve("native-run-replay.frames");
            if (!Files.exists(journal) || Files.size(journal) == 0) {
                throw new AssertionError("Expected non-empty native-run-replay.frames journal");
            }
            System.out.println("NativeRunRelaySelfTest: PASS (2 TCP peers, map consensus, 2-epoch CombatStateSynchronizer + combat + journal; no game runtime)");
        } finally {
            exec.shutdownNow();
        }
    }

    private static RunWire waitForKind(RunPeer peer, int kind) throws Exception {
        while (true) {
            RunWire m = pollWait(peer);
            if (m.kind == kind) { return m; }
        }
    }

    private static CombatStateSynchronizer.SyncedCombatSetup driveSync(RunPeer peer, CombatStateSynchronizer sync) throws Exception {
        while (!sync.isSyncComplete()) {
            RunWire m = pollWait(peer);
            if (m.kind == RunWire.SYNC_PLAYER_DATA) {
                sync.onSyncPlayerDataReceived(m.sequence, PlayerSyncSnapshot.fromBytes(m.rawBytes));
            } else if (m.kind == RunWire.SYNC_RNG) {
                sync.onSyncRngReceived(m.sequence, RunRngSet.fromBytes(m.rawBytes));
            }
        }
        return sync.consumeCompletedSync();
    }

    private static CombatStateSynchronizer.SyncedCombatSetup driveSyncWithHostRelease(
            RunPeer peer, CombatStateSynchronizer hostSync, String session) throws Exception {
        while (!hostSync.isSyncComplete()) {
            RunWire m = pollWait(peer);
            if (m.kind == RunWire.SYNC_PLAYER_DATA) {
                CombatStateSynchronizer.SyncEmission em = hostSync.onSyncPlayerDataReceived(
                        m.sequence, PlayerSyncSnapshot.fromBytes(m.rawBytes));
                if (em.hostRngToBroadcast != null) {
                    peer.send(RunWire.syncRng(session, "A", em.epoch, em.hostRngToBroadcast.toBytes()));
                }
            } else if (m.kind == RunWire.SYNC_RNG) {
                hostSync.onSyncRngReceived(m.sequence, RunRngSet.fromBytes(m.rawBytes));
            }
        }
        return hostSync.consumeCompletedSync();
    }
}
