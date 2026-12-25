package io.spirecoop.core;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-Java self-test verifying STS2-aligned two-tier RNG ({@link RunRngSet} + {@link PlayerRngSet}),
 * {@link PlayerSyncSnapshot} (including Act 4 all-players 3-key rule), and
 * {@link CombatStateSynchronizer} (early arrival buffering, Host RNG barrier, mutation lock,
 * disconnect unblocking, and continuous multi-epoch sync).
 */
public final class CombatStateSyncSelfTest {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) { throw new AssertionError("FAILED: " + msg); }
    }

    private static PlayerSyncSnapshot samplePlayer(String pid, String cls, int hp, int maxHp, int gold,
                                                   boolean r, boolean s, boolean e, PlayerRngSet rng) {
        return new PlayerSyncSnapshot(
                pid, cls, hp, maxHp, gold,
                "DEFECT".equals(cls) ? 3 : 0, 3, 5, 3, 75,
                r, s, e,
                Arrays.asList(
                        new PlayerSyncSnapshot.CardEntry("Strike_R", 0, 0),
                        new PlayerSyncSnapshot.CardEntry("Bash", 1, 0, true, false, false),
                        new PlayerSyncSnapshot.CardEntry("RitualDagger", 1, 21)
                ),
                Arrays.asList(
                        new PlayerSyncSnapshot.RelicEntry("Burning Blood", -1),
                        new PlayerSyncSnapshot.RelicEntry("Pen Nib", 7)
                ),
                Arrays.asList("Fire Potion", "Potion Slot", "Block Potion"),
                rng
        );
    }

    public static void main(String[] args) throws Exception {
        // 1. Two-tier RNG determinism & isolation across players
        RunRngSet runRng1 = RunRngSet.initial(20261225L);
        RunRngSet runRng2 = RunRngSet.initial(20261225L);
        check(runRng1.equals(runRng2), "Identical run seeds produce identical RunRngSet");
        check(runRng1.checksum().equals(runRng2.checksum()), "RunRngSet checksum deterministic");
        check(runRng1.map().seed() == 20261225L && runRng1.shuffle().seed() == 20261225L, "STS1 baseline seed preserved");
        check(runRng1.combatPotion().seed() != runRng1.shuffle().seed(), "Combat potion RNG uses isolated salt");

        RunRngSet advanced = runRng1.withCombatCounters(4, 17, 9, 12, 3, 1);
        RunRngSet rtRun = RunRngSet.fromBytes(advanced.toBytes());
        check(advanced.equals(rtRun), "RunRngSet binary round-trip exact");
        check(rtRun.ai().counter() == 17 && rtRun.shuffle().counter() == 9, "RunRngSet counters preserved");

        PlayerRngSet rngA = PlayerRngSet.initial(20261225L, "A");
        PlayerRngSet rngB = PlayerRngSet.initial(20261225L, "B");
        PlayerRngSet rngC = PlayerRngSet.initial(20261225L, "C");
        check(rngA.playerSeed() != rngB.playerSeed() && rngB.playerSeed() != rngC.playerSeed(),
                "Distinct players derive independent out-of-combat PlayerRngSet seeds");
        check(rngA.rewardsCard().seed() != rngA.shops().seed() && rngA.shops().seed() != rngA.events().seed(),
                "Per-player RNG sub-streams are mutually independent");
        PlayerRngSet rngAAdv = rngA.withCounters(11, 4, 8, 2, 1, 5, 3, 2, 10);
        check(rngAAdv.equals(PlayerRngSet.fromBytes(rngAAdv.toBytes())), "PlayerRngSet binary round-trip exact");

        // 2. PlayerSyncSnapshot round-trip & Act 4 all-players 3-key rule
        PlayerSyncSnapshot snapA = samplePlayer("A", "IRONCLAD", 68, 80, 145, true, true, true, rngAAdv);
        PlayerSyncSnapshot snapBNoEmerald = samplePlayer("B", "THE_SILENT", 54, 70, 210, true, true, false, rngB);
        PlayerSyncSnapshot snapBAllKeys = samplePlayer("B", "THE_SILENT", 54, 70, 210, true, true, true, rngB);
        check(snapA.equals(PlayerSyncSnapshot.fromBytes(snapA.toBytes())), "PlayerSyncSnapshot binary round-trip exact");
        check(snapA.hasAllKeys(), "Player A has all 3 keys");
        check(!snapBNoEmerald.hasAllKeys(), "Player B missing emerald key");
        check(!PlayerSyncSnapshot.allPlayersHaveAllKeys(Arrays.asList(snapA, snapBNoEmerald)),
                "Act 4 MUST stay locked if ANY player lacks a key");
        check(PlayerSyncSnapshot.allPlayersHaveAllKeys(Arrays.asList(snapA, snapBAllKeys)),
                "Act 4 unlocks ONLY when EVERY player holds Ruby+Sapphire+Emerald");

        // 3. CombatStateSynchronizer: out-of-order / early arrival BEFORE startSync + Host RNG barrier
        List<String> roster = Arrays.asList("A", "B", "C");
        CombatStateSynchronizer hostSync = new CombatStateSynchronizer("s1", roster, "A", true);
        CombatStateSynchronizer clientBSync = new CombatStateSynchronizer("s1", roster, "B", false);
        CombatStateSynchronizer clientCSync = new CombatStateSynchronizer("s1", roster, "C", false);
        PlayerSyncSnapshot snapC = samplePlayer("C", "DEFECT", 61, 75, 88, false, true, false, rngC);

        // Client B finishes room first and calls startSync BEFORE Host or Client C!
        CombatStateSynchronizer.SyncEmission bEmit = clientBSync.startSync(snapBNoEmerald, null);
        check(bEmit.epoch == 1 && bEmit.playerDataToSend.equals(snapBNoEmerald) && bEmit.hostRngToBroadcast == null,
                "Client B emits SyncPlayerData only, never SyncRng");
        check(clientBSync.isMutationLocked() && !clientBSync.isSyncComplete(), "Client B locked while syncing");
        boolean lockedBlocked = false;
        try { clientBSync.assertCanMutateState(); } catch (IllegalStateException ex) { lockedBlocked = true; }
        check(lockedBlocked, "Mutation guard throws during active sync window");

        // Deliver B's SyncPlayerData to Host and Client C BEFORE they even call startSync()!
        CombatStateSynchronizer.SyncEmission hPreB = hostSync.onSyncPlayerDataReceived(1, bEmit.playerDataToSend);
        check(hPreB.hostRngToBroadcast == null && hostSync.state() == CombatStateSynchronizer.State.IDLE,
                "Host buffers early SyncPlayerData while IDLE");
        clientCSync.onSyncPlayerDataReceived(1, bEmit.playerDataToSend);

        // Host calls startSync now (still missing C -> MUST NOT broadcast SyncRng yet!)
        CombatStateSynchronizer.SyncEmission hEmit = hostSync.startSync(snapA, advanced);
        check(hEmit.epoch == 1 && hEmit.hostRngToBroadcast == null,
                "Host holds SyncRng until ALL active peers' SyncPlayerData arrive");
        clientBSync.onSyncPlayerDataReceived(1, hEmit.playerDataToSend);
        clientCSync.onSyncPlayerDataReceived(1, hEmit.playerDataToSend);
        check(!clientBSync.isSyncComplete(), "Client B cannot finish without C and SyncRng");

        // Client C finally calls startSync
        CombatStateSynchronizer.SyncEmission cEmit = clientCSync.startSync(snapC, null);
        clientBSync.onSyncPlayerDataReceived(1, cEmit.playerDataToSend);
        // Even with ALL 3 SyncPlayerData present on B, B STILL MUST NOT complete until Host's SyncRng arrives!
        check(!clientBSync.isSyncComplete(), "Clients MUST wait for Host SyncRng even after all SyncPlayerData arrive");

        // Host receives C's SyncPlayerData -> barrier releases Host's snapshotted SyncRng!
        CombatStateSynchronizer.SyncEmission hRelease = hostSync.onSyncPlayerDataReceived(1, cEmit.playerDataToSend);
        check(hRelease.hostRngToBroadcast != null && hRelease.hostRngToBroadcast.equals(advanced),
                "Host releases exact snapshotted RunRngSet once all SyncPlayerData are held");
        check(hostSync.isSyncComplete(), "Host sync completes on release");

        // Clients receive Host SyncRng -> all 3 peers produce IDENTICAL canonical setup & syncHash!
        clientBSync.onSyncRngReceived(1, hRelease.hostRngToBroadcast);
        clientCSync.onSyncRngReceived(1, hRelease.hostRngToBroadcast);
        check(clientBSync.isSyncComplete() && clientCSync.isSyncComplete(), "All clients complete after SyncRng");

        CombatStateSynchronizer.SyncedCombatSetup setupA = hostSync.consumeCompletedSync();
        CombatStateSynchronizer.SyncedCombatSetup setupB = clientBSync.consumeCompletedSync();
        CombatStateSynchronizer.SyncedCombatSetup setupC = clientCSync.consumeCompletedSync();
        check(setupA.syncHash.equals(setupB.syncHash) && setupB.syncHash.equals(setupC.syncHash),
                "All 3 peers agree on bit-identical SyncedCombatSetup SHA-256");
        check(setupA.players.size() == 3 && setupA.players.get(0).playerId().equals("A")
                && setupA.players.get(1).playerId().equals("B") && setupA.players.get(2).playerId().equals("C"),
                "Players canonically ordered by roster regardless of arrival order");
        check(!setupA.allPlayersHaveAllKeys(), "Synced setup reflects team 3-key status");
        check(!hostSync.isMutationLocked() && hostSync.state() == CombatStateSynchronizer.State.IDLE,
                "Synchronizer resets to IDLE after consumeCompletedSync");

        // 4. Epoch 2 + peer disconnect unblocking
        RunRngSet epoch2Rng = advanced.withCombatCounters(8, 31, 14, 20, 6, 2);
        CombatStateSynchronizer.SyncEmission h2 = hostSync.startSync(snapA, epoch2Rng);
        CombatStateSynchronizer.SyncEmission b2 = clientBSync.startSync(snapBAllKeys, null);
        hostSync.onSyncPlayerDataReceived(2, b2.playerDataToSend);
        clientBSync.onSyncPlayerDataReceived(2, h2.playerDataToSend);
        check(!hostSync.isSyncComplete(), "Epoch 2 waiting on C");
        // C disconnects -> Host releases SyncRng for remaining peers A & B!
        CombatStateSynchronizer.SyncEmission discRelease = hostSync.onPeerDisconnected("C");
        check(discRelease.hostRngToBroadcast != null && discRelease.hostRngToBroadcast.equals(epoch2Rng),
                "Peer disconnect unblocks Host SyncRng release");
        clientBSync.onPeerDisconnected("C");
        clientBSync.onSyncRngReceived(2, discRelease.hostRngToBroadcast);
        CombatStateSynchronizer.SyncedCombatSetup setupA2 = hostSync.consumeCompletedSync();
        CombatStateSynchronizer.SyncedCombatSetup setupB2 = clientBSync.consumeCompletedSync();
        check(setupA2.epoch == 2 && setupA2.syncHash.equals(setupB2.syncHash),
                "Remaining peers converge identically after mid-sync disconnect");
        check(setupA2.allPlayersHaveAllKeys(), "Remaining peers A & B both hold all 3 keys");

        // 5. Defensive rejection of malformed/trailing bytes
        boolean rejected = false;
        try {
            byte[] bad = Arrays.copyOf(advanced.toBytes(), advanced.toBytes().length + 1);
            RunRngSet.fromBytes(bad);
        } catch (IOException ex) { rejected = true; }
        check(rejected, "Trailing bytes in RunRngSet rejected");

        boolean badSnap = false;
        try {
            PlayerSyncSnapshot.fromBytes(new byte[]{0, 0, 0, 99});
        } catch (IOException ex) { badSnap = true; }
        check(badSnap, "Unsupported PlayerSyncSnapshot version rejected");

        // 6. NativeCoopSave round-trip & SHA-256 tamper detection
        NativeCoopSave save = new NativeCoopSave(20261225L, 20, 3, 50, epoch2Rng, Arrays.asList(snapA, snapBAllKeys));
        byte[] saveBytes = save.toBytes();
        NativeCoopSave loaded = NativeCoopSave.fromBytes(saveBytes);
        check(save.equals(loaded), "NativeCoopSave round-trip exact");
        check(loaded.allPlayersHaveAllKeys() && loaded.ascensionLevel == 20 && loaded.runRng.ai().counter() == 31,
                "NativeCoopSave preserves A20, keys, and continuous RunRngSet");
        boolean tamperedRejected = false;
        try {
            byte[] badSave = saveBytes.clone();
            badSave[badSave.length - 1] ^= 0x55;
            NativeCoopSave.fromBytes(badSave);
        } catch (IOException ex) { tamperedRejected = true; }
        check(tamperedRejected, "NativeCoopSave rejects tampered bytes via SHA-256");

        System.out.println("CombatStateSyncSelfTest: PASS (" + checks + " checks; pure core RNG & CombatStateSynchronizer, no game runtime)");
    }
}
