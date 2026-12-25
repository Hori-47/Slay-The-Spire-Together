package io.spirecoop.mod;

import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.core.Settings;
import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.CardPlayInput;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.CombatStateSynchronizer;
import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerQueueDriver;
import io.spirecoop.core.PlayerRngSet;
import io.spirecoop.core.PlayerSyncSnapshot;
import io.spirecoop.core.PotionUseInput;
import io.spirecoop.core.RunRngSet;
import io.spirecoop.transport.RunPeer;
import io.spirecoop.transport.RunWire;

import java.io.EOFException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stage 2 isolated real-game multi-process harness verifying STS2-aligned:
 * - Two-tier RNG ({@link RunRngSet} shared continuous across combats + {@link PlayerRngSet} independent per player)
 * - {@link CombatStateSynchronizer} over real TCP ({@code NativeRunRelay}) with out-of-order SyncPlayerData + Host-gated SyncRng
 * - Live {@link ResumableVanillaCombatAdapter} hydration from {@link CombatStateSynchronizer.SyncedCombatSetup}
 *   (including relic counters, RitualDagger misc, bottled cards, potions, vanilla MonsterHelper encounters)
 * - Continuous RunRngSet counter advancement across 2 consecutive live STS1 fights + 2x offline replay
 * - Act 4 all-players 3-key rule transition (Epoch 1 false -> Epoch 2 true)
 */
final class NativeSyncCombatHarness {
    private static final long RUN_SEED = 20261231L;

    private final String runId = System.getProperty("spirecoop.runId", "");
    private final String localPlayer = System.getProperty("spirecoop.networkPlayer", "A");
    private final String replayFile = System.getProperty("spirecoop.replayFile", "");
    private final List<String> roster = Arrays.asList("A", "B");
    private final List<String> checks = new ArrayList<String>();
    private final List<String> committedHashes = new ArrayList<String>();
    private final Map<Long, PlayerActionQueues.Kind> combatBoundaryKinds = new LinkedHashMap<Long, PlayerActionQueues.Kind>();
    private final Set<Long> myQueuedActions = new HashSet<Long>();

    private Path root;
    private RunPeer peer;
    private CombatStateSynchronizer synchronizer;
    private RunRngSet hostRunRng;
    private PlayerSyncSnapshot localSnapshot;
    private PlayerRngSet localPlayerRng;
    private ResumableVanillaCombatAdapter adapter;
    private PlayerQueueDriver driver;

    private int frames;
    private boolean done;
    private boolean ready;
    private boolean sentFinalReady;
    private boolean oldFast;
    private int stage = 0; // 0=init, 1=sync1, 2=combat1, 3=sync2, 4=combat2, 5=closing
    private long activeCombatId = 0;
    private long clientSeq = 0;
    private boolean startBattleSent;
    private long reportedAction = 0;
    private long submittedChoiceAction = 0;
    private int unconfirmedSubmits = 0;
    private int combatCommittedCount = 0;
    private RunRngSet rngAfterCombat1;
    private RunRngSet rngAfterCombat2;

    // Replay state
    private final List<RunWire> replayFrames = new ArrayList<RunWire>();
    private int replayCursor;
    private int replayRound;
    private final List<String> firstReplayHashes = new ArrayList<String>();
    private int replayHashIdx;

    private String session() {
        return System.getProperty("spirecoop.networkSession", "native-sync-session");
    }

    void tick() {
        if (done || !"native-sync-v1".equals(System.getProperty("spirecoop.harness"))) {
            return;
        }
        try {
            if (++frames == 1) {
                initialize();
            }
            if (frames < 30) {
                return;
            }
            if (frames > 24000) {
                throw new IllegalStateException("NativeSyncCombatHarness frame budget exceeded (stage=" + stage + ")");
            }
            if (!replayFile.isEmpty()) {
                tickReplay();
            } else {
                tickNetwork();
            }
        } catch (Throwable err) {
            err.printStackTrace();
            finish(err);
        }
    }

    private void initialize() throws Exception {
        root = IsolatedRuntime.require();
        oldFast = Settings.FAST_MODE;
        Settings.FAST_MODE = Boolean.parseBoolean(System.getProperty("spirecoop.fastMode", "true"));
        if (!replayFile.isEmpty()) {
            try (InputStream in = Files.newInputStream(Paths.get(replayFile))) {
                while (true) {
                    try { replayFrames.add(RunWire.read(in)); }
                    catch (EOFException eof) { break; }
                }
            }
            checks.add("loaded " + replayFrames.size() + " native replay frames");
            beginReplayRound();
        } else {
            int port = Integer.parseInt(System.getProperty("spirecoop.networkPort"));
            String token = System.getProperty("spirecoop.networkToken");
            String runtimeHash = System.getProperty("spirecoop.runtimeHash");
            peer = new RunPeer("127.0.0.1", port, session(), localPlayer, token, runtimeHash);
            boolean isHost = "A".equals(localPlayer);
            synchronizer = new CombatStateSynchronizer(session(), roster, localPlayer, isHost);
            hostRunRng = isHost ? RunRngSet.initial(RUN_SEED) : null;
            localPlayerRng = PlayerRngSet.initial(RUN_SEED, localPlayer);
            localSnapshot = buildEpoch1LocalSnapshot(localPlayer, localPlayerRng);
        }
    }

    private static PlayerSyncSnapshot buildEpoch1LocalSnapshot(String pid, PlayerRngSet baseRng) {
        if ("A".equals(pid)) {
            PlayerRngSet rngA = baseRng.withCounters(4, 1, 2, 1, 0, 1, 0, 5, 0);
            return new PlayerSyncSnapshot(
                    "A", "IRONCLAD", 72, 80, 135, 0, 3, 5, 3, 75,
                    false, true, true, // missing Ruby Key in Epoch 1
                    Arrays.asList(
                            new PlayerSyncSnapshot.CardEntry("Strike_R", 1, 0),
                            new PlayerSyncSnapshot.CardEntry("Strike_R", 1, 0),
                            new PlayerSyncSnapshot.CardEntry("Bash", 1, 0, true, false, false),
                            new PlayerSyncSnapshot.CardEntry("Cleave", 1, 0),
                            new PlayerSyncSnapshot.CardEntry("RitualDagger", 1, 25),
                            new PlayerSyncSnapshot.CardEntry("Defend_R", 0, 0)
                    ),
                    Arrays.asList(
                            new PlayerSyncSnapshot.RelicEntry("Burning Blood", -1),
                            new PlayerSyncSnapshot.RelicEntry("Pen Nib", 8)
                    ),
                    Arrays.asList("Fire Potion", "Potion Slot", "Potion Slot"),
                    rngA
            );
        } else {
            PlayerRngSet rngB = baseRng.withCounters(7, 2, 5, 2, 1, 0, 1, 3, 10);
            return new PlayerSyncSnapshot(
                    "B", "THE_SILENT", 63, 70, 180, 0, 3, 5, 3, 75,
                    true, true, true, // B already holds all 3 keys
                    Arrays.asList(
                            new PlayerSyncSnapshot.CardEntry("Strike_G", 1, 0),
                            new PlayerSyncSnapshot.CardEntry("Strike_G", 1, 0),
                            new PlayerSyncSnapshot.CardEntry("Neutralize", 1, 0),
                            new PlayerSyncSnapshot.CardEntry("Survivor", 0, 0),
                            new PlayerSyncSnapshot.CardEntry("Defend_G", 0, 0),
                            new PlayerSyncSnapshot.CardEntry("Defend_G", 0, 0)
                    ),
                    Arrays.asList(
                            new PlayerSyncSnapshot.RelicEntry("Ring of the Snake", -1),
                            new PlayerSyncSnapshot.RelicEntry("Vajra", -1)
                    ),
                    Arrays.asList("Block Potion", "Potion Slot", "Potion Slot"),
                    rngB
            );
        }
    }

    private static PlayerSyncSnapshot mutateBetweenCombats(PlayerSyncSnapshot after1) {
        PlayerRngSet nextRng = after1.playerRng().withCounters(
                after1.playerRng().rewardsCard().counter() + 3,
                after1.playerRng().rewardsPotion().counter() + 1,
                after1.playerRng().shops().counter() + ("B".equals(after1.playerId()) ? 4 : 0),
                after1.playerRng().relics().counter(),
                after1.playerRng().treasure().counter(),
                after1.playerRng().events().counter() + 1,
                after1.playerRng().transformations().counter(),
                after1.playerRng().cardBlizzRandomizer(),
                after1.playerRng().potionBlizzMod()
        );
        boolean ruby = "A".equals(after1.playerId()) ? true : after1.hasRubyKey();
        int hp = Math.min(after1.maxHp(), after1.currentHp() + 5);
        return new PlayerSyncSnapshot(
                after1.playerId(), after1.characterClass(), hp, after1.maxHp(), after1.gold() + 25,
                after1.maxOrbs(), after1.energyPerTurn(), after1.handSize(), after1.potionSlots(),
                after1.purgeCost(), ruby, after1.hasSapphireKey(), after1.hasEmeraldKey(),
                after1.masterDeck(), after1.relics(), after1.potions(), nextRng
        );
    }

    private void tickNetwork() throws Exception {
        RunWire msg;
        while ((msg = peer.poll()) != null) {
            switch (msg.kind) {
                case RunWire.READY:
                    if ("done".equals(msg.playerId)) {
                        finish(null);
                        return;
                    }
                    if (!ready) {
                        ready = true;
                        stage = 1;
                        if ("B".equals(localPlayer)) {
                            beginLocalSync();
                        }
                    }
                    break;
                case RunWire.SYNC_PLAYER_DATA: {
                    PlayerSyncSnapshot snap = PlayerSyncSnapshot.fromBytes(msg.rawBytes);
                    CombatStateSynchronizer.SyncEmission em = synchronizer.onSyncPlayerDataReceived(msg.sequence, snap);
                    if (em.hostRngToBroadcast != null) {
                        peer.send(RunWire.syncRng(session(), localPlayer, em.epoch, em.hostRngToBroadcast.toBytes()));
                    }
                    checkSyncReadyAndStartCombat();
                    break;
                }
                case RunWire.SYNC_RNG: {
                    RunRngSet rng = RunRngSet.fromBytes(msg.rawBytes);
                    synchronizer.onSyncRngReceived(msg.sequence, rng);
                    checkSyncReadyAndStartCombat();
                    break;
                }
                case RunWire.COMBAT_EVENT:
                    if (msg.combatEvent.kind == PlayerActionQueues.Kind.ENQUEUE
                            && msg.combatEvent.command != null
                            && localPlayer.equals(msg.combatEvent.command.getPlayerId())) {
                        unconfirmedSubmits = Math.max(0, unconfirmedSubmits - 1);
                        myQueuedActions.add(msg.combatEvent.action);
                    } else if (msg.combatEvent.kind == PlayerActionQueues.Kind.COMPLETE) {
                        myQueuedActions.remove(msg.combatEvent.action);
                        if (submittedChoiceAction == msg.combatEvent.action) {
                            submittedChoiceAction = 0L;
                        }
                    }
                    if (msg.combatEvent.kind == PlayerActionQueues.Kind.PAUSE
                            || msg.combatEvent.kind == PlayerActionQueues.Kind.COMPLETE
                            || msg.combatEvent.kind == PlayerActionQueues.Kind.END_COMBAT) {
                        combatBoundaryKinds.put(msg.combatEvent.sequence, msg.combatEvent.kind);
                    }
                    driver.submit(msg.combatEvent);
                    break;
                case RunWire.COMBAT_COMMITTED:
                    combatCommittedCount++;
                    committedHashes.add("C" + msg.combatId + ":" + msg.sequence + ":" + msg.hash);
                    if (msg.combatId == activeCombatId
                            && combatBoundaryKinds.get(msg.sequence) == PlayerActionQueues.Kind.END_COMBAT) {
                        onCombatFinishedNetwork();
                    }
                    break;
                default:
                    break;
            }
        }

        if (!ready) { return; }

        if (stage == 1 && "A".equals(localPlayer) && synchronizer.state() == CombatStateSynchronizer.State.IDLE && frames >= 50) {
            beginLocalSync();
        }
        if (stage == 3 && synchronizer.state() == CombatStateSynchronizer.State.IDLE) {
            beginLocalSync();
        }

        if ((stage == 2 || stage == 4) && driver != null) {
            long before = driver.acceptedEvent();
            driver.tick();
            long after = driver.acceptedEvent();
            if (after > before && combatBoundaryKinds.containsKey(after)) {
                String hash = Checksums.sha256(driver.canonicalBytes());
                peer.send(RunWire.combatChecksum(session(), localPlayer, activeCombatId, after, hash));
                reportedAction = 0;
            }
            long act = driver.activeAction();
            AsyncActionAdapter.Progress obs = driver.observation();
            if (act != 0 && obs != null && reportedAction != act) {
                if (obs.getStatus() == AsyncActionAdapter.Status.WAITING_CHOICE) {
                    peer.send(RunWire.combatPauseReport(session(), localPlayer, activeCombatId,
                            act, obs.getChoiceId(), obs.getOwnerId()));
                    reportedAction = act;
                } else if (obs.getStatus() == AsyncActionAdapter.Status.COMPLETE) {
                    peer.send(RunWire.combatCompleteReport(session(), localPlayer, activeCombatId,
                            act, adapter.finished()));
                    reportedAction = act;
                }
            }
            driveAutoPilotCombat();
        }

        if (stage == 5 && !sentFinalReady) {
            sentFinalReady = true;
            peer.send(RunWire.ready(session(), localPlayer));
        }
    }

    private void beginLocalSync() {
        CombatStateSynchronizer.SyncEmission em = synchronizer.startSync(localSnapshot, hostRunRng);
        peer.send(RunWire.syncPlayerData(session(), localPlayer, em.epoch, em.playerDataToSend.toBytes()));
        if (em.hostRngToBroadcast != null) {
            peer.send(RunWire.syncRng(session(), localPlayer, em.epoch, em.hostRngToBroadcast.toBytes()));
        }
        checkSyncReadyAndStartCombat();
    }

    private void checkSyncReadyAndStartCombat() {
        if (!synchronizer.isSyncComplete()) { return; }
        CombatStateSynchronizer.SyncedCombatSetup setup = synchronizer.consumeCompletedSync();
        committedHashes.add("SYNC:" + setup.epoch + ":" + setup.syncHash);
        if (setup.epoch == 1) {
            if (setup.allPlayersHaveAllKeys()) {
                throw new IllegalStateException("Epoch 1 should NOT unlock Act 4 while A lacks Ruby Key");
            }
            checks.add("epoch 1 CombatStateSynchronizer complete (allKeys=false, syncHash=" + setup.syncHash.substring(0, 12) + ")");
            startSyncedCombat(setup, "Jaw Worm");
            stage = 2;
        } else if (setup.epoch == 2) {
            if (!setup.allPlayersHaveAllKeys()) {
                throw new IllegalStateException("Epoch 2 MUST unlock Act 4 when both A and B hold all 3 keys");
            }
            checks.add("epoch 2 CombatStateSynchronizer complete (allKeys=true, continuous aiRng=" + setup.runRng.ai().counter()
                    + ", shuffleRng=" + setup.runRng.shuffle().counter() + ")");
            startSyncedCombat(setup, "Cultist");
            stage = 4;
        }
    }

    private void startSyncedCombat(CombatStateSynchronizer.SyncedCombatSetup setup, String vanillaEncounter) {
        activeCombatId = setup.epoch;
        combatBoundaryKinds.clear();
        myQueuedActions.clear();
        adapter = new ResumableVanillaCombatAdapter(setup, vanillaEncounter, null, false, 1);
        driver = new PlayerQueueDriver(session(), activeCombatId, roster, 4096, 512, adapter);
        clientSeq = 0;
        startBattleSent = false;
        reportedAction = 0;
        submittedChoiceAction = 0;
        unconfirmedSubmits = 0;
    }

    private void onCombatFinishedNetwork() {
        if (!adapter.won()) {
            throw new IllegalStateException("Expected combat victory at epoch " + activeCombatId);
        }
        RunRngSet postRng = adapter.exportRunRngSet();
        PlayerSyncSnapshot postLocal = adapter.exportPlayerSyncSnapshot(localPlayer, localSnapshot);
        if (activeCombatId == 1) {
            rngAfterCombat1 = postRng;
            if (rngAfterCombat1.shuffle().counter() <= 0 || rngAfterCombat1.ai().counter() <= 0) {
                throw new IllegalStateException("Combat 1 did not advance RunRngSet counters: " + rngAfterCombat1);
            }
            // Verify Fire Potion was consumed and written back into PlayerSyncSnapshot
            if ("A".equals(localPlayer) && !"Potion Slot".equals(postLocal.potions().get(0))) {
                throw new IllegalStateException("Expected A's Fire Potion to be consumed in combat 1");
            }
            checks.add("combat 1 finished with continuous RunRngSet (" + rngAfterCombat1 + ")");
            if ("A".equals(localPlayer)) {
                hostRunRng = rngAfterCombat1;
            }
            localSnapshot = mutateBetweenCombats(postLocal);
            adapter = null;
            driver = null;
            stage = 3;
        } else if (activeCombatId == 2) {
            rngAfterCombat2 = postRng;
            if (rngAfterCombat2.shuffle().counter() <= rngAfterCombat1.shuffle().counter()
                    || rngAfterCombat2.ai().counter() <= rngAfterCombat1.ai().counter()) {
                throw new IllegalStateException("Combat 2 did not continuously advance RunRngSet: "
                        + rngAfterCombat1 + " -> " + rngAfterCombat2);
            }
            checks.add("combat 2 finished with continuous RunRngSet (" + rngAfterCombat2 + ")");
            adapter = null;
            driver = null;
            stage = 5;
        }
    }

    private String firstLivingEnemy() {
        for (String id : adapter.enemyIds()) {
            if (adapter.enemyAlive(id)) { return id; }
        }
        return null;
    }

    private void driveAutoPilotCombat() {
        if (!adapter.started()) {
            if ("A".equals(localPlayer) && !startBattleSent) {
                peer.send(RunWire.combatCommand(new Command(session(), localPlayer, ++clientSeq, "START_BATTLE", new byte[0])));
                startBattleSent = true;
                unconfirmedSubmits++;
            }
            return;
        }
        if (adapter.finished() || driver.activeAction() != 0) { return; }
        if (adapter.isOwnerSuspended(localPlayer)) {
            long actId = adapter.suspendedActionId(localPlayer);
            if (actId != 0L && submittedChoiceAction != actId) {
                long cid = adapter.suspendedChoiceId(localPlayer);
                byte[] payload = adapter.autoChoicePayload(localPlayer);
                peer.send(RunWire.combatChoice(new PlayerChoice(session(), localPlayer, actId, cid, payload)));
                submittedChoiceAction = actId;
            }
            return;
        }
        if (adapter.ended(localPlayer) || unconfirmedSubmits > 0 || !myQueuedActions.isEmpty() || !adapter.actorIdle(localPlayer)) { return; }
        int myIdx = roster.indexOf(localPlayer);
        boolean otherReady = false;
        for (int i = 0; i < roster.size(); i++) {
            if (i != myIdx && !adapter.ended(roster.get(i)) && !adapter.isOwnerSuspended(roster.get(i))) {
                otherReady = true;
                break;
            }
        }
        if (otherReady && (combatCommittedCount % roster.size()) != myIdx) { return; }

        String target = firstLivingEnemy();
        if (target == null) { return; }
        if ("A".equals(localPlayer) && adapter.canUsePotion(localPlayer, 0)) {
            peer.send(RunWire.combatCommand(new Command(session(), localPlayer, ++clientSeq, "USE_POTION",
                    new PotionUseInput(0, target).encode())));
            unconfirmedSubmits++;
            return;
        }
        String playable = adapter.automaticPlayCard(localPlayer, target);
        if (playable != null) {
            String cardTarget = adapter.cardNeedsTarget(localPlayer, playable) ? target : "";
            peer.send(RunWire.combatCommand(new Command(session(), localPlayer, ++clientSeq, "PLAY_CARD",
                    new CardPlayInput(playable, cardTarget).encode())));
            unconfirmedSubmits++;
            return;
        }
        peer.send(RunWire.combatCommand(new Command(session(), localPlayer, ++clientSeq, "END_TURN", new byte[0])));
        unconfirmedSubmits++;
    }

    private void beginReplayRound() {
        replayCursor = 0;
        replayHashIdx = 0;
        synchronizer = new CombatStateSynchronizer(session(), roster, "A", false);
        adapter = null;
        driver = null;
    }

    private void tickReplay() throws Exception {
        while (replayCursor < replayFrames.size()) {
            RunWire frame = replayFrames.get(replayCursor);
            if (frame.kind == RunWire.SYNC_PLAYER_DATA) {
                PlayerSyncSnapshot snap = PlayerSyncSnapshot.fromBytes(frame.rawBytes);
                if ("A".equals(snap.playerId()) && synchronizer.state() == CombatStateSynchronizer.State.IDLE) {
                    synchronizer.startSync(snap, null);
                } else {
                    synchronizer.onSyncPlayerDataReceived(frame.sequence, snap);
                }
                replayCursor++;
            } else if (frame.kind == RunWire.SYNC_RNG) {
                RunRngSet rng = RunRngSet.fromBytes(frame.rawBytes);
                synchronizer.onSyncRngReceived(frame.sequence, rng);
                if (!synchronizer.isSyncComplete()) {
                    throw new IllegalStateException("Replay synchronizer incomplete after SYNC_RNG at epoch " + frame.sequence);
                }
                CombatStateSynchronizer.SyncedCombatSetup setup = synchronizer.consumeCompletedSync();
                recordReplayHash("SYNC:" + setup.epoch + ":" + setup.syncHash);
                startSyncedCombat(setup, setup.epoch == 1 ? "Jaw Worm" : "Cultist");
                replayCursor++;
                return;
            } else if (frame.kind == RunWire.COMBAT_EVENT) {
                driver.submit(frame.combatEvent);
                replayCursor++;
                driver.tick();
                return;
            } else if (frame.kind == RunWire.COMBAT_COMMITTED) {
                if (driver.acceptedEvent() < frame.sequence) {
                    driver.tick();
                    return;
                }
                String actual = Checksums.sha256(driver.canonicalBytes());
                if (!actual.equals(frame.hash)) {
                    throw new IllegalStateException("Replay combat hash mismatch at combat " + frame.combatId + " seq " + frame.sequence);
                }
                recordReplayHash("C" + frame.combatId + ":" + frame.sequence + ":" + actual);
                replayCursor++;
                return;
            } else {
                replayCursor++;
            }
        }
        checks.add("native sync replay round " + replayRound + " passed (" + replayHashIdx + " sync+combat hashes)");
        if (++replayRound == 2) {
            finish(null);
        } else {
            beginReplayRound();
        }
    }

    private void recordReplayHash(String entry) {
        if (replayRound == 0) {
            firstReplayHashes.add(entry);
            committedHashes.add(entry);
        } else if (!firstReplayHashes.get(replayHashIdx).equals(entry)) {
            throw new IllegalStateException("Second replay round diverged at index " + replayHashIdx);
        }
        replayHashIdx++;
    }

    private void finish(Throwable failure) {
        done = true;
        Settings.FAST_MODE = oldFast;
        if (peer != null) { try { peer.close(); } catch (Throwable ignored) { } }
        try {
            if (root != null) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("status", failure == null ? "passed" : "failed");
                out.put("runId", runId);
                out.put("player", localPlayer);
                out.put("replayMode", !replayFile.isEmpty());
                out.put("committedHashes", committedHashes);
                out.put("committedCount", committedHashes.size());
                if (rngAfterCombat1 != null) { out.put("rngAfterCombat1", rngAfterCombat1.toString()); }
                if (rngAfterCombat2 != null) { out.put("rngAfterCombat2", rngAfterCombat2.toString()); }
                out.put("checks", checks);
                out.put("failure", failure == null ? null : failure.toString());
                Path tmp = root.resolve("result-" + runId + ".json.tmp");
                Path dst = root.resolve("result-" + runId + ".json");
                Files.write(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(out).getBytes(StandardCharsets.UTF_8));
                Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable ignored) { }
    }
}
