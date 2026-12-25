package io.spirecoop.mod;

import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerQueueDriver;
import io.spirecoop.core.ProtocolException;
import io.spirecoop.transport.SchedulerPeer;
import io.spirecoop.transport.SchedulerWire;

import java.io.EOFException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Explicitly gated isolated-process harness for multi-queue PlayerQueueDriver +
 * ResumableVanillaCombatAdapter. Supports 2-4 players across all four vanilla characters
 * and consecutive multi-combat generation isolation.
 */
final class MultiQueueCombatHarness {
    private final String runId = System.getProperty("spirecoop.runId", "");
    private final String fixture = System.getProperty("spirecoop.mqFixture", "concurrent-choice");
    private final String networkPlayer = System.getProperty("spirecoop.networkPlayer", "");
    private final String replayFile = System.getProperty("spirecoop.replayFile", "");
    private final String replayFile2 = System.getProperty("spirecoop.replayFile2", "");
    private final List<String> checks = new ArrayList<String>();
    private final List<String> committedHashes = new ArrayList<String>();

    private Path root;
    private ResumableVanillaCombatAdapter adapter;
    private PlayerQueueDriver driver;
    private SchedulerPeer peer;
    private boolean oldFast;
    private boolean done;
    private int frames;
    private int replayRound;
    private long combatId = 1L;
    private String activeFixture;
    private PlayerActionQueues.Event capturedStaleEvent;
    private boolean staleRejectionVerified;
    private Object ambientPlayer, ambientManager, ambientNode, ambientDeathScreen;
    private int ambientEnergy, ambientPoisonKills;

    // Network state
    private boolean ready;
    private boolean networkFinished;
    private boolean sentFinalReady;
    private long reportedAction;
    private int committedCount;
    private int localCompletions;
    private final Map<Long, PlayerActionQueues.Kind> boundaryKinds = new LinkedHashMap<Long, PlayerActionQueues.Kind>();
    private final Map<String, Long> pausedActionsByOwner = new LinkedHashMap<String, Long>();
    private int pilotStep;
    private long clientSeq;

    // Replay state
    private final List<SchedulerWire> replayFrames = new ArrayList<SchedulerWire>();
    private int replayCursor;
    private final List<String> firstReplayHashes = new ArrayList<String>();
    private int replayStageHashesOffset;

    private String session() {
        return System.getProperty("spirecoop.networkSession", "0123456789abcdef0123456789abcdef");
    }

    private boolean isMultiCombat() {
        return "multi-combat".equals(fixture);
    }

    private List<String> rosterFor(String fx) {
        if ("party4-all-classes".equals(fx)) {
            return Arrays.asList("A", "B", "C", "D");
        }
        if ("choice-screens".equals(fx)) {
            return Arrays.asList("A", "B", "C");
        }
        return Arrays.asList("A", "B");
    }

    void tick() {
        if (done || !"multi-queue-v1".equals(System.getProperty("spirecoop.harness"))) {
            return;
        }
        try {
            if (++frames == 1) {
                initialize();
            }
            if (frames < 30) {
                return;
            }
            if (frames > 15000) {
                throw new IllegalStateException("Frame budget exceeded");
            }
            if (driver == null) {
                begin();
            }
            if (!replayFile.isEmpty()) {
                tickReplay();
            } else {
                tickNetwork();
            }
            require(AbstractDungeon.player == ambientPlayer
                    && AbstractDungeon.actionManager == ambientManager
                    && AbstractDungeon.currMapNode == ambientNode
                    && EnergyPanel.totalCount == ambientEnergy
                    && com.megacrit.cardcrawl.characters.AbstractPlayer.poisonKillCount == ambientPoisonKills
                    && AbstractDungeon.deathScreen == ambientDeathScreen,
                    "Ambient globals restored after each tick");
        } catch (Throwable failure) {
            failure.printStackTrace();
            finish(failure);
        }
    }

    private void initialize() throws Exception {
        root = IsolatedRuntime.require();
        oldFast = Settings.FAST_MODE;
        Settings.FAST_MODE = Boolean.parseBoolean(System.getProperty("spirecoop.fastMode", "false"));
        ambientPlayer = AbstractDungeon.player;
        ambientManager = AbstractDungeon.actionManager;
        ambientNode = AbstractDungeon.currMapNode;
        ambientDeathScreen = AbstractDungeon.deathScreen;
        ambientEnergy = EnergyPanel.totalCount;
        ambientPoisonKills = com.megacrit.cardcrawl.characters.AbstractPlayer.poisonKillCount;
    }

    private void begin() throws Exception {
        activeFixture = isMultiCombat() ? (combatId == 1L ? "suspend-kill" : "multi-combat-2") : fixture;
        adapter = new ResumableVanillaCombatAdapter(activeFixture, combatId);
        driver = new PlayerQueueDriver(session(), combatId, rosterFor(activeFixture), 4096, 512, adapter);
        boundaryKinds.clear();
        pausedActionsByOwner.clear();
        reportedAction = 0;
        committedCount = 0;
        localCompletions = 0;
        pilotStep = 0;
        clientSeq = 0;
        ready = false;
        networkFinished = false;
        sentFinalReady = false;

        if (combatId == 2L && capturedStaleEvent != null) {
            boolean rejected = false;
            try {
                driver.submit(capturedStaleEvent);
            } catch (ProtocolException expected) {
                rejected = true;
            }
            require(rejected, "Combat 2 driver must reject stale Combat 1 event");
            staleRejectionVerified = true;
            checks.add("combat 2 rejected stale combat 1 event cleanly without corrupting driver");
        }

        if (!replayFile.isEmpty()) {
            replayFrames.clear();
            String path = (combatId == 2L && !replayFile2.isEmpty()) ? replayFile2 : replayFile;
            loadReplayFrames(path);
            replayCursor = 0;
            return;
        }
        if (networkPlayer.isEmpty() || !adapter.hasPlayer(networkPlayer)) {
            throw new IllegalArgumentException("Network player required for multi-queue harness");
        }
        int port = combatId == 2L
                ? Integer.parseInt(System.getProperty("spirecoop.networkPort2"))
                : Integer.parseInt(System.getProperty("spirecoop.networkPort"));
        peer = new SchedulerPeer(
                port,
                session(),
                networkPlayer,
                System.getProperty("spirecoop.networkToken"),
                System.getProperty("spirecoop.runtimeHash"));
    }

    private void loadReplayFrames(String path) throws Exception {
        try (InputStream in = Files.newInputStream(Paths.get(path))) {
            while (true) {
                try {
                    replayFrames.add(SchedulerWire.read(in));
                } catch (EOFException eof) {
                    break;
                }
            }
        }
        require(!replayFrames.isEmpty(), "Replay file must not be empty");
    }

    private void tickReplay() {
        while (replayCursor < replayFrames.size()) {
            SchedulerWire frame = replayFrames.get(replayCursor);
            if (frame.kind == SchedulerWire.EVENT) {
                if (combatId == 1L && capturedStaleEvent == null) {
                    capturedStaleEvent = frame.event;
                }
                driver.submit(frame.event);
                replayCursor++;
                driver.tick();
                return;
            } else if (frame.kind == SchedulerWire.COMMITTED) {
                if (driver.acceptedEvent() < frame.sequence) {
                    driver.tick();
                    return;
                }
                require(driver.acceptedEvent() == frame.sequence, "Replay overshot committed boundary");
                String actualHash = Checksums.sha256(driver.canonicalBytes());
                require(actualHash.equals(frame.hash), "Replay hash diverged at combat " + combatId + " event " + frame.sequence);
                committedCount++;
                verifyBoundary(activeFixture, committedCount);
                int idx = replayStageHashesOffset + committedCount - 1;
                if (replayRound == 0) {
                    firstReplayHashes.add(actualHash);
                    committedHashes.add(actualHash);
                } else {
                    require(firstReplayHashes.get(idx).equals(actualHash),
                            "Second replay round diverged at index " + idx);
                }
                checks.add("replay round " + replayRound + " combat " + combatId + " boundary " + committedCount + " (event " + frame.sequence + "): hash & assertions passed");
                replayCursor++;
                return;
            } else {
                throw new IllegalStateException("Unexpected frame in replay: " + frame.kind);
            }
        }
        if (driver.activeAction() != 0) {
            driver.tick();
            return;
        }
        int expected = expectedBoundaries(activeFixture);
        require(expected < 0 ? (committedCount > 0 && adapter.won()) : (committedCount == expected),
                "Unexpected replay boundary count: " + committedCount + " (expected=" + expected + ")");
        if (isMultiCombat() && combatId == 1L) {
            replayStageHashesOffset += committedCount;
            combatId = 2L;
            driver = null;
            return;
        }
        if (++replayRound == 2) {
            if (isMultiCombat()) {
                require(staleRejectionVerified, "Stale event rejection must be verified");
            }
            checks.add("Offline replay passed twice across " + firstReplayHashes.size() + " boundaries for fixture " + fixture);
            finish(null);
        } else {
            combatId = 1L;
            replayStageHashesOffset = 0;
            driver = null;
        }
    }

    private void tickNetwork() {
        SchedulerWire msg;
        while ((msg = peer.poll()) != null) {
            switch (msg.kind) {
                case SchedulerWire.READY:
                    require(session().equals(msg.sessionId), "Ready session mismatch");
                    if ("done".equals(msg.playerId)) {
                        require(committedCount == expectedBoundaries(activeFixture), "Done before expected boundaries");
                        networkFinished = true;
                    } else {
                        require(networkPlayer.equals(msg.playerId) && !ready, "Ready player mismatch");
                        ready = true;
                    }
                    break;
                case SchedulerWire.EVENT:
                    if (combatId == 1L && capturedStaleEvent == null) {
                        capturedStaleEvent = msg.event;
                    }
                    driver.submit(msg.event);
                    if (msg.event.kind == PlayerActionQueues.Kind.PAUSE
                            || msg.event.kind == PlayerActionQueues.Kind.COMPLETE
                            || msg.event.kind == PlayerActionQueues.Kind.END_COMBAT) {
                        boundaryKinds.put(msg.event.sequence, msg.event.kind);
                    }
                    if (msg.event.kind == PlayerActionQueues.Kind.PAUSE) {
                        pausedActionsByOwner.put(msg.event.choiceOwner, msg.event.action);
                    }
                    break;
                case SchedulerWire.COMMITTED:
                    require(session().equals(msg.sessionId) && driver.acceptedEvent() == msg.sequence,
                            "Committed sequence mismatch");
                    String localHash = Checksums.sha256(driver.canonicalBytes());
                    require(localHash.equals(msg.hash), "Committed hash differs from local driver");
                    committedCount++;
                    committedHashes.add(msg.hash);
                    verifyBoundary(activeFixture, committedCount);
                    checks.add("network combat " + combatId + " boundary " + committedCount + " (event " + msg.sequence + "): hash & assertions passed");
                    if (boundaryKinds.get(msg.sequence) == PlayerActionQueues.Kind.END_COMBAT && !sentFinalReady) {
                        peer.send(SchedulerWire.ready(session(), networkPlayer));
                        sentFinalReady = true;
                    }
                    break;
                default:
                    throw new IllegalStateException("Unexpected scheduler message: " + msg.kind);
            }
        }

        if (networkFinished) {
            peer.close();
            peer = null;
            if (isMultiCombat() && combatId == 1L) {
                checks.add("TCP combat 1 completed; transitioning same JVM to combat 2");
                combatId = 2L;
                driver = null;
                return;
            }
            if (isMultiCombat()) {
                require(staleRejectionVerified, "Stale event rejection must be verified");
            }
            checks.add("TCP multi-queue combat verified across " + committedHashes.size() + " boundaries for fixture " + fixture);
            finish(null);
            return;
        }

        if (ready && !sentFinalReady) {
            drivePilot(activeFixture);
        }

        long before = driver.acceptedEvent();
        driver.tick();
        long after = driver.acceptedEvent();
        if (after > before && boundaryKinds.containsKey(after)) {
            PlayerActionQueues.Kind kind = boundaryKinds.get(after);
            if (kind == PlayerActionQueues.Kind.COMPLETE) {
                localCompletions++;
            }
            String hash = Checksums.sha256(driver.canonicalBytes());
            peer.send(SchedulerWire.checksum(session(), networkPlayer, after, hash));
            reportedAction = 0;
        }

        long active = driver.activeAction();
        AsyncActionAdapter.Progress obs = driver.observation();
        if (active != 0 && obs != null && reportedAction != active) {
            if (obs.getStatus() == AsyncActionAdapter.Status.WAITING_CHOICE) {
                peer.send(SchedulerWire.pauseReport(session(), networkPlayer, active, obs.getChoiceId(), obs.getOwnerId()));
                reportedAction = active;
            } else if (obs.getStatus() == AsyncActionAdapter.Status.COMPLETE) {
                boolean combatOver = adapter.won() || adapter.defeated() || (localCompletions + 1 >= targetCompletions(activeFixture));
                peer.send(SchedulerWire.completeReport(session(), networkPlayer, active, combatOver));
                reportedAction = active;
            }
        }
    }

    private void drivePilot(String fx) {
        if ("concurrent-choice".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendCard("A/survivor", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 4 && pausedActionsByOwner.containsKey("A")) { sendChoice(pausedActionsByOwner.get("A"), "A/spare-1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 5) { sendCard("A/strike", "enemy/0"); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 6) { sendEndTurn(); pilotStep = 4; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendCard("B/bash", "enemy/0"); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 2) { sendCard("B/strike", "enemy/0"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 3) { sendEndTurn(); pilotStep = 3; }
            }
        } else if ("dual-choice".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendCard("A/survivor", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 3 && pausedActionsByOwner.containsKey("A")) { sendChoice(pausedActionsByOwner.get("A"), "A/spare-1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 5) { sendEndTurn(); pilotStep = 3; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendCard("B/survivor", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 2 && pausedActionsByOwner.containsKey("B")) { sendChoice(pausedActionsByOwner.get("B"), "B/spare-1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 4) { sendEndTurn(); pilotStep = 3; }
            }
        } else if ("suspend-kill".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendCard("A/survivor", ""); pilotStep = 1; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendCard("B/strike", "enemy/0"); pilotStep = 1; }
            }
        } else if ("multi-combat-2".equals(fx)) {
            if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendCard("B/bash", "enemy/0"); pilotStep = 1; }
            } else if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendCard("A/strike", "enemy/0"); pilotStep = 1; }
            }
        } else if ("general-combat".equals(fx)) {
            if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendCard("B/acrobatics", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 5 && pausedActionsByOwner.containsKey("B")) { sendChoice(pausedActionsByOwner.get("B"), "B/defend-1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 6) { sendPotion(0, ""); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 7) { sendPotion(1, ""); pilotStep = 4; }
                else if (pilotStep == 4 && committedCount == 8) { sendCard("B/strike-1", "enemy/0"); pilotStep = 5; }
                else if (pilotStep == 5 && committedCount == 10) { sendEndTurn(); pilotStep = 6; }
            } else if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendPotion(1, ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 2) { sendPotion(0, "enemy/1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 3) { sendCard("A/cleave", ""); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 4) { sendCard("A/pommel", "enemy/0"); pilotStep = 4; }
                else if (pilotStep == 4 && committedCount == 9) { sendEndTurn(); pilotStep = 5; }
            }
        } else if ("vanilla-splits-rebirth".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendStartBattle(); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 1) { sendPotion(0, "enemy/0"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 4) { sendEndTurn(); pilotStep = 3; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 2) { sendCard("B/eruption", "enemy/1"); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 3) { sendCard("B/strike-1", "enemy/1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 5) { sendEndTurn(); pilotStep = 3; }
            }
        } else if ("vanilla-act4-heart".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendStartBattle(); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 1) { sendCard("A/bash", "enemy/0"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 3) { sendEndTurn(); pilotStep = 3; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 2) { sendCard("B/defend-1", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 4) { sendEndTurn(); pilotStep = 2; }
            }
        } else if ("vanilla-bosses".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendStartBattle(); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 1) { sendCard("A/bash", "enemy/1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 6) { sendEndTurn(); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 8) { sendPotion(0, "enemy/0"); pilotStep = 4; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 2) {
                    String m = adapter.findHandCardByCardId("B", "Miracle");
                    require(m != null, "Watcher Miracle present");
                    sendCard(m, "");
                    pilotStep = 1;
                } else if (pilotStep == 1 && committedCount == 3) { sendCard("B/eruption", "enemy/0"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 4) { sendCard("B/strike-1", "enemy/0"); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 5) { sendCard("B/strike-2", "enemy/0"); pilotStep = 4; }
                else if (pilotStep == 4 && committedCount == 7) { sendEndTurn(); pilotStep = 5; }
            }
        } else if ("choice-screens".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendCard("A/cut", "enemy/0"); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 5 && pausedActionsByOwner.containsKey("A")) { sendChoice(pausedActionsByOwner.get("A"), "A/draw-1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 6) { sendCard("A/wish", ""); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 7 && pausedActionsByOwner.containsKey("A")) { sendChoice(pausedActionsByOwner.get("A"), "0"); pilotStep = 4; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendCard("B/prepared", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 4 && pausedActionsByOwner.containsKey("B")) { sendChoice(pausedActionsByOwner.get("B"), "B/strike-1,B/defend-1"); pilotStep = 2; }
            } else if ("C".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 2) { sendCard("C/headbutt", "enemy/0"); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 3 && pausedActionsByOwner.containsKey("C")) { sendChoice(pausedActionsByOwner.get("C"), "C/disc-1"); pilotStep = 2; }
            }
        } else if ("party4-all-classes".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendStartBattle(); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 8) { sendCard("A/bash", "enemy/0"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 12) { sendEndTurn(); pilotStep = 3; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendCard("B/survivor", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 9 && pausedActionsByOwner.containsKey("B")) { sendChoice(pausedActionsByOwner.get("B"), "B/spare-1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 13) { sendEndTurn(); pilotStep = 3; }
            } else if ("C".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 2) { sendCard("C/zap", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 3) { sendCard("C/dualcast", ""); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 10) { sendEndTurn(); pilotStep = 3; }
            } else if ("D".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 4) {
                    String miracleId = adapter.findHandCardByCardId("D", "Miracle");
                    require(miracleId != null, "Watcher must have generated Miracle from PureWater");
                    sendCard(miracleId, "");
                    pilotStep = 1;
                } else if (pilotStep == 1 && committedCount == 5) { sendCard("D/vigilance", ""); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 6) { sendCard("D/eruption", "enemy/0"); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 7) { sendCard("D/strike-1", "enemy/0"); pilotStep = 4; }
                else if (pilotStep == 4 && committedCount == 11) { sendEndTurn(); pilotStep = 5; }
            }
        }
    }

    private void sendStartBattle() {
        peer.send(SchedulerWire.command(new Command(session(), networkPlayer, ++clientSeq, "START_BATTLE", new byte[0])));
    }

    private void sendCard(String cardId, String targetId) {
        byte[] payload = adapter.playPayload(networkPlayer, cardId, targetId);
        peer.send(SchedulerWire.command(new Command(session(), networkPlayer, ++clientSeq, "PLAY_CARD", payload)));
    }

    private void sendPotion(int slot, String targetId) {
        byte[] payload = adapter.potionPayload(networkPlayer, slot, targetId);
        peer.send(SchedulerWire.command(new Command(session(), networkPlayer, ++clientSeq, "USE_POTION", payload)));
    }

    private void sendEndTurn() {
        peer.send(SchedulerWire.command(new Command(session(), networkPlayer, ++clientSeq, "END_TURN", new byte[0])));
    }

    private void sendChoice(long actionId, String cardId) {
        peer.send(SchedulerWire.choice(new PlayerChoice(session(), networkPlayer, actionId, 1,
                ResumableVanillaCombatAdapter.cardPayload(cardId))));
    }

    private int targetCompletions(String fx) {
        if ("concurrent-choice".equals(fx)) { return 6; }
        if ("dual-choice".equals(fx)) { return 4; }
        if ("suspend-kill".equals(fx)) { return 1; }
        if ("multi-combat-2".equals(fx)) { return 2; }
        if ("general-combat".equals(fx)) { return 10; }
        if ("choice-screens".equals(fx)) { return 4; }
        if ("vanilla-bosses".equals(fx)) { return 9; }
        if ("vanilla-splits-rebirth".equals(fx)) { return 6; }
        if ("vanilla-act4-heart".equals(fx)) { return 5; }
        if ("party4-all-classes".equals(fx)) { return 13; }
        if ("arena-coop".equals(fx)) { return Integer.MAX_VALUE; }
        throw new IllegalStateException("Unknown fixture: " + fx);
    }

    private int expectedBoundaries(String fx) {
        if ("concurrent-choice".equals(fx)) { return 8; }
        if ("dual-choice".equals(fx)) { return 7; }
        if ("suspend-kill".equals(fx)) { return 3; }
        if ("multi-combat-2".equals(fx)) { return 3; }
        if ("general-combat".equals(fx)) { return 12; }
        if ("choice-screens".equals(fx)) { return 9; }
        if ("vanilla-bosses".equals(fx)) { return 10; }
        if ("vanilla-splits-rebirth".equals(fx)) { return 7; }
        if ("vanilla-act4-heart".equals(fx)) { return 6; }
        if ("party4-all-classes".equals(fx)) { return 15; }
        if ("arena-coop".equals(fx)) { return -1; }
        throw new IllegalStateException("Unknown fixture: " + fx);
    }

    private void verifyBoundary(String fx, int boundary) {
        if ("concurrent-choice".equals(fx)) {
            switch (boundary) {
                case 1:
                    require(adapter.suspendedCount() == 1 && !adapter.actorIdle("A") && adapter.actorIdle("B"), "A suspended on discard choice while B is idle");
                    require(adapter.block("A") == 8 && adapter.energy("A") == 2 && adapter.enemyHealth() == 100, "A gained 8 block before pausing on discard");
                    break;
                case 2:
                    require(adapter.suspendedCount() == 1 && !adapter.actorIdle("A") && adapter.actorIdle("B"), "A remains suspended while B resolves Bash");
                    require(adapter.enemyHealth() == 92 && adapter.vulnerable() == 2 && adapter.energy("B") == 1, "B Bash dealt 8 damage and applied 2 Vulnerable");
                    require(adapter.block("A") == 8 && adapter.energy("A") == 2, "A state untouched while B acted");
                    break;
                case 3:
                    require(adapter.suspendedCount() == 1 && adapter.enemyHealth() == 83 && adapter.energy("B") == 0, "B Strike dealt 9 vulnerable damage while A still paused");
                    break;
                case 4:
                    require(adapter.suspendedCount() == 1 && adapter.ended("B") && !adapter.ended("A") && adapter.round() == 1, "B ended turn without triggering enemy turn while A paused");
                    break;
                case 5:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A"), "A resumed and completed Survivor cleanly");
                    require(adapter.discarded("A", "A/spare-1") && adapter.handCount("A") == 2 && adapter.discardCount("A") == 2, "A discarded chosen card A/spare-1");
                    break;
                case 6:
                    require(adapter.enemyHealth() == 74 && adapter.energy("A") == 1, "A Strike dealt 9 vulnerable damage after resuming");
                    break;
                case 7:
                    require(adapter.round() == 2 && adapter.health("A") == 70 && adapter.health("B") == 80, "Shared enemy turn completed; A block absorbed 3 damage");
                    require("A".equals(adapter.lastEnemyTarget()) && adapter.lastEnemyBlockLoss() == 3, "Enemy targeted A and removed 3 block");
                    require(adapter.handCount("A") == 2 && adapter.handCount("B") == 2 && adapter.energy("A") == 3 && adapter.energy("B") == 3, "Round 2 draw and energy recharge for both players");
                    break;
                case 8:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B"), "Clean combat end boundary");
                    break;
                default:
                    throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("dual-choice".equals(fx)) {
            switch (boundary) {
                case 1: require(adapter.suspendedCount() == 1 && adapter.block("A") == 8, "A paused"); break;
                case 2: require(adapter.suspendedCount() == 2 && !adapter.actorIdle("A") && !adapter.actorIdle("B") && adapter.block("A") == 8 && adapter.block("B") == 8, "Both A and B suspended simultaneously"); break;
                case 3: require(adapter.suspendedCount() == 1 && adapter.actorIdle("B") && !adapter.actorIdle("A") && adapter.discarded("B", "B/spare-1"), "B resumed and completed first while A stayed suspended"); break;
                case 4: require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.discarded("A", "A/spare-1"), "A resumed and completed second"); break;
                case 5: require(adapter.ended("B") && !adapter.ended("A") && adapter.round() == 1, "B ended turn"); break;
                case 6: require(adapter.round() == 2 && adapter.health("A") == 70 && adapter.health("B") == 70 && "A".equals(adapter.lastEnemyTarget()) && adapter.lastEnemyBlockLoss() == 3, "Shared round 2 after dual choice"); break;
                case 7: require(adapter.suspendedCount() == 0, "Clean dual-choice combat end"); break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("suspend-kill".equals(fx)) {
            switch (boundary) {
                case 1: require(adapter.suspendedCount() == 1 && adapter.enemyHealth() == 6, "A paused before B kills enemy"); break;
                case 2: require(adapter.enemyHealth() == 0 && adapter.won() && adapter.suspendedCount() == 1, "B killed enemy while A was still suspended"); break;
                case 3: require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B") && adapter.won(), "END_COMBAT cleanly cancelled A's suspended action"); break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("multi-combat-2".equals(fx)) {
            switch (boundary) {
                case 1: require(adapter.enemyHealth() == 6 && adapter.vulnerable() == 2 && adapter.energy("B") == 1, "Combat 2 Bash dealt 8 damage + 2 Vulnerable"); break;
                case 2: require(adapter.enemyHealth() == 0 && adapter.won() && adapter.energy("A") == 2, "Combat 2 Strike killed vulnerable enemy"); break;
                case 3: require(adapter.suspendedCount() == 0 && adapter.won(), "Combat 2 ended cleanly"); break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("general-combat".equals(fx)) {
            switch (boundary) {
                case 1:
                    require(adapter.suspendedCount() == 1 && adapter.energy("B") == 2 && adapter.handCount("B") == 5
                            && adapter.drawCount("B") == 0 && "A".equals(adapter.enemyIntentTarget("enemy/0"))
                            && "B".equals(adapter.enemyIntentTarget("enemy/1")),
                            "Acrobatics drew 3 cards and paused on discard with deterministic enemy intent targets");
                    break;
                case 2:
                    require(adapter.suspendedCount() == 1 && adapter.block("A") == 12 && adapter.potionEmpty("A", 1)
                            && adapter.energy("A") == 3, "BlockPotion gave 12 block to A while B suspended");
                    break;
                case 3:
                    require(adapter.suspendedCount() == 1 && adapter.enemyHealth("enemy/1") == 20
                            && adapter.enemyHealth("enemy/0") == 25 && adapter.potionEmpty("A", 0),
                            "FirePotion dealt 20 damage to enemy/1 only");
                    break;
                case 4:
                    require(adapter.suspendedCount() == 1 && adapter.enemyHealth("enemy/0") == 17
                            && adapter.enemyHealth("enemy/1") == 12 && adapter.energy("A") == 2,
                            "Cleave dealt 8 AoE damage to both enemies");
                    break;
                case 5:
                    require(adapter.suspendedCount() == 1 && adapter.enemyHealth("enemy/0") == 8
                            && adapter.energy("A") == 1 && adapter.handCount("A") == 3 && adapter.drawCount("A") == 1,
                            "Pommel Strike dealt 9 damage to enemy/0 and drew 1 card");
                    break;
                case 6:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("B")
                            && adapter.handCount("B") == 4 && adapter.discarded("B", "B/defend-1"),
                            "B resumed Acrobatics and discarded B/defend-1");
                    break;
                case 7:
                    require(adapter.powerAmount("B", "Strength") == 2 && adapter.powerAmount("A", "Strength") == 0
                            && adapter.potionEmpty("B", 0), "StrengthPotion granted +2 Strength to B only");
                    break;
                case 8:
                    require(adapter.energy("B") == 4 && adapter.potionEmpty("B", 1),
                            "EnergyPotion granted +2 Energy to B only");
                    break;
                case 9:
                    require(!adapter.enemyAlive("enemy/0") && adapter.enemyAlive("enemy/1") && !adapter.won()
                            && adapter.enemyHealth("enemy/0") == 0 && adapter.energy("B") == 3,
                            "Strength-boosted Strike killed enemy/0 while enemy/1 survived");
                    break;
                case 10:
                    require(adapter.ended("A") && adapter.round() == 1, "A ended turn");
                    break;
                case 11:
                    require(adapter.round() == 2 && adapter.health("A") == 80 && adapter.health("B") == 67
                            && "B".equals(adapter.lastEnemyTarget()) && !adapter.enemyAlive("enemy/0")
                            && adapter.enemyHealth("enemy/1") == 12 && adapter.energy("A") == 3 && adapter.energy("B") == 3,
                            "Surviving enemy/1 attacked its previewed target B for 3 damage; Round 2 started");
                    break;
                case 12:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B"),
                            "Clean general-combat end");
                    break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("vanilla-splits-rebirth".equals(fx)) {
            switch (boundary) {
                case 1:
                    require(adapter.enemyHealth("enemy/0") == 36 && adapter.enemyHealth("enemy/1") == 12,
                            "SlimeBoss (36 HP) and AwakenedOne (12 HP) initialized cleanly");
                    break;
                case 2:
                    require(adapter.enemyHealth("enemy/0") == 16 && adapter.enemyAlive("enemy/0"),
                            "SlimeBoss took 20 dmg to 16 HP (below 50% split threshold)");
                    break;
                case 3:
                    require(adapter.enemyHealth("enemy/1") == 3, "AwakenedOne at 3 HP");
                    break;
                case 4:
                    require(adapter.enemyHalfDead("enemy/1") && !adapter.won(),
                            "AwakenedOne entered halfDead Phase 1 without falsely ending combat");
                    break;
                case 5:
                    require(adapter.ended("A") && adapter.round() == 1, "A ended turn");
                    break;
                case 6:
                    require(adapter.round() == 2 && !adapter.enemyAlive("enemy/0")
                            && adapter.spawnedMonsterCount() == 2 && adapter.livingEnemyCount() == 3
                            && !adapter.enemyHalfDead("enemy/1") && adapter.enemyAlive("enemy/1")
                            && adapter.enemyHealth("enemy/1") == 300,
                            "SlimeBoss split into 2 dynamically registered slimes AND AwakenedOne rebirthed from halfDead to Phase 2 300 HP (got spawned="
                                    + adapter.spawnedMonsterCount() + ", living=" + adapter.livingEnemyCount()
                                    + ", awkHp=" + adapter.enemyHealth("enemy/1") + ", awkHalfDead=" + adapter.enemyHalfDead("enemy/1") + ")");
                    break;
                case 7:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B"),
                            "Clean vanilla-splits-rebirth END_COMBAT");
                    break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("vanilla-act4-heart".equals(fx)) {
            switch (boundary) {
                case 1:
                    ResumableVanillaCombatAdapter.validateVanillaCatalogRuntime();
                    require(adapter.enemyPowerAmount("enemy/0", "Invincible") == 200
                            && adapter.enemyPowerAmount("enemy/0", "BeatOfDeath") == 2
                            && adapter.enemyPowerAmount("enemy/1", "Artifact") == 2,
                            "Act 4 A20 CorruptHeart has Invincible(200) + BeatOfDeath(2) and SpireShield has Artifact(2)");
                    break;
                case 2:
                    require(adapter.enemyHealth("enemy/0") == 792 && adapter.health("A") == 78
                            && adapter.enemyPowerAmount("enemy/0", "Invincible") == 192,
                            "CorruptHeart BeatOfDeath dealt 2 to A and Invincible decremented 200->192");
                    break;
                case 3:
                    require(adapter.health("B") == 72 && adapter.block("B") == 3,
                            "CorruptHeart BeatOfDeath hit B's Block (5->3) cleanly");
                    break;
                case 4:
                    require(adapter.ended("A") && adapter.round() == 1, "A ended turn");
                    break;
                case 5:
                    int totalCardsA = adapter.handCount("A") + adapter.drawCount("A") + adapter.discardCount("A");
                    require(adapter.round() == 2 && totalCardsA == 10 && adapter.energy("A") == 2,
                            "CorruptHeart Turn 1 Debilitate added 5 Statuses via ShowCardAndAddToDrawPileEffect (totalA="
                                    + totalCardsA + ", energyA=" + adapter.energy("A") + ")");
                    break;
                case 6:
                    if (!replayFile.isEmpty() && replayRound == 0) {
                        int encChecks = ResumableVanillaCombatAdapter.validateAllEncountersRuntime();
                        require(encChecks >= 110, "All 55+ vanilla encounters validated at A0 & A20 (" + encChecks + ")");
                        checks.add("live-runtime validated " + encChecks + " A0/A20 vanilla encounters (init+preBattle+rollMove+createIntent)");
                    }
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B"),
                            "Clean vanilla-act4-heart END_COMBAT");
                    break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("vanilla-bosses".equals(fx)) {
            switch (boundary) {
                case 1: // START_BATTLE: TheGuardian has Mode Shift (30) & Donu has Artifact (2)!
                    require(adapter.enemyPowerAmount("enemy/0", "Mode Shift") == 30
                            && adapter.enemyPowerAmount("enemy/1", "Artifact") == 2,
                            "Real Boss usePreBattleAction applied Mode Shift (30) on TheGuardian and Artifact (2) on Donu");
                    break;
                case 2: // A Bash on Donu: Artifact blocks Vulnerable (Artifact 2->1, Vuln=0, HP=37)
                    require(adapter.enemyHealth("enemy/1") == 37
                            && adapter.enemyPowerAmount("enemy/1", "Artifact") == 1
                            && adapter.vulnerable("enemy/1") == 0,
                            "Donu Artifact blocked Bash Vulnerable and decremented to 1");
                    break;
                case 3: // B Miracle (+1 energy)
                    require(adapter.energy("B") == 4, "Watcher Miracle granted +1 energy");
                    break;
                case 4: // B Eruption on TheGuardian (9 dmg -> HP=41, Mode Shift 30->21)
                    require(adapter.enemyHealth("enemy/0") == 41 && "Wrath".equals(adapter.stanceId("B")),
                            "Eruption dealt 9 to TheGuardian and entered Wrath");
                    break;
                case 5: // B Strike 1 in Wrath on TheGuardian (12 dmg -> HP=29, Mode Shift 21->9)
                    require(adapter.enemyHealth("enemy/0") == 29, "Wrath Strike dealt 12 to TheGuardian");
                    break;
                case 6: // B Strike 2 in Wrath on TheGuardian (12 dmg -> HP=17, triggers real Mode Shift +20 Block!)
                    require(adapter.enemyHealth("enemy/0") == 17 && adapter.enemyBlock("enemy/0") == 20
                            && adapter.enemyPowerAmount("enemy/0", "Mode Shift") == 0,
                            "TheGuardian triggered real Mode Shift into Defensive Mode (+20 Block)");
                    break;
                case 7: // A END_TURN
                    require(adapter.ended("A") && adapter.round() == 1, "A ended turn");
                    break;
                case 8: // B END_TURN -> Real Bosses take turns (Donu buffs +3 Str; Guardian gains Sharp Hide!) -> Round 2!
                    require(adapter.round() == 2 && adapter.enemyPowerAmount("enemy/1", "Strength") == 3
                            && adapter.enemyPowerAmount("enemy/0", "Strength") == 3
                            && adapter.enemyPowerAmount("enemy/0", "Sharp Hide") == 3,
                            "Donu Circle of Power buffed both bosses +3 Strength and TheGuardian gained Sharp Hide (3) in Round 2");
                    break;
                case 9: // A FirePotion (20 dmg) kills TheGuardian (17 HP) -> real onBossVictoryLogic() safely guarded!
                    require(!adapter.enemyAlive("enemy/0") && adapter.enemyAlive("enemy/1") && !adapter.won(),
                            "FirePotion killed TheGuardian cleanly (CoopBossVictoryPatch guarded die()) while Donu survived");
                    break;
                case 10: // END_COMBAT
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B"),
                            "Clean vanilla-bosses END_COMBAT");
                    break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("choice-screens".equals(fx)) {
            switch (boundary) {
                case 1:
                    require(adapter.suspendedCount() == 1 && "GRID".equals(adapter.suspendedScreenKind("A"))
                            && adapter.enemyHealth() == 93 && adapter.energy("A") == 4,
                            "A CutThroughFate dealt 7 and suspended on Scry GRID screen");
                    break;
                case 2:
                    require(adapter.suspendedCount() == 2 && "HAND_SELECT".equals(adapter.suspendedScreenKind("B"))
                            && adapter.choiceRequiredMin("B") == 2 && adapter.handCount("B") == 4,
                            "B Prepared+ drew 2 and suspended on 2-card HAND_SELECT while A remained suspended");
                    break;
                case 3:
                    require(adapter.suspendedCount() == 3 && "GRID".equals(adapter.suspendedScreenKind("C"))
                            && adapter.enemyHealth() == 84 && adapter.energy("C") == 2,
                            "All 3 players simultaneously suspended on GRID (Scry), HAND_SELECT (x2), and GRID (Headbutt)");
                    break;
                case 4:
                    require(adapter.suspendedCount() == 2 && adapter.actorIdle("C")
                            && adapter.drawCount("C") == 1 && adapter.discardCount("C") == 2,
                            "C Headbutt moved C/disc-1 (Bash) from discard pile onto draw pile");
                    break;
                case 5:
                    require(adapter.suspendedCount() == 1 && adapter.actorIdle("B")
                            && adapter.handCount("B") == 2 && adapter.discardCount("B") == 3
                            && adapter.discarded("B", "B/strike-1") && adapter.discarded("B", "B/defend-1"),
                            "B Prepared+ discarded both chosen cards simultaneously");
                    break;
                case 6:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A")
                            && adapter.discarded("A", "A/draw-1") && adapter.handCount("A") == 2 && adapter.drawCount("A") == 1,
                            "A Scry discarded A/draw-1 and drew A/draw-2");
                    break;
                case 7:
                    require(adapter.suspendedCount() == 1 && "CARD_REWARD".equals(adapter.suspendedScreenKind("A"))
                            && adapter.choiceOptionIds("A").size() == 3 && adapter.energy("A") == 1,
                            "A Wish suspended on ChooseOneAction CARD_REWARD with 3 options");
                    break;
                case 8:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A")
                            && adapter.powerAmount("A", "Strength") == 3 && adapter.powerAmount("B", "Strength") == 0
                            && adapter.powerAmount("C", "Strength") == 0,
                            "A Wish BecomeAlmighty granted +3 Strength to A only");
                    break;
                case 9:
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B") && adapter.actorIdle("C"),
                            "Clean choice-screens END_COMBAT");
                    break;
                default: throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        } else if ("arena-coop".equals(fx)) {
            require(adapter.playerCount() == 2 && adapter.monsterPreparations() == 1, "Arena invariants");
        } else if ("choice-screens".equals(fx)) {
            if ("A".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 0) { sendCard("A/cut", "enemy/0"); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 5 && pausedActionsByOwner.containsKey("A")) { sendChoice(pausedActionsByOwner.get("A"), "A/draw-1"); pilotStep = 2; }
                else if (pilotStep == 2 && committedCount == 6) { sendCard("A/wish", ""); pilotStep = 3; }
                else if (pilotStep == 3 && committedCount == 7 && pausedActionsByOwner.containsKey("A")) { sendChoice(pausedActionsByOwner.get("A"), "0"); pilotStep = 4; }
            } else if ("B".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 1) { sendCard("B/prepared", ""); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 4 && pausedActionsByOwner.containsKey("B")) { sendChoice(pausedActionsByOwner.get("B"), "B/strike-1,B/defend-1"); pilotStep = 2; }
            } else if ("C".equals(networkPlayer)) {
                if (pilotStep == 0 && committedCount == 2) { sendCard("C/headbutt", "enemy/0"); pilotStep = 1; }
                else if (pilotStep == 1 && committedCount == 3 && pausedActionsByOwner.containsKey("C")) { sendChoice(pausedActionsByOwner.get("C"), "C/disc-1"); pilotStep = 2; }
            }
        } else if ("party4-all-classes".equals(fx)) {
            switch (boundary) {
                case 1: // START_BATTLE
                    require(adapter.playerCount() == 4 && adapter.monsterPreparations() == 1, "4 players prepared, shared monster prepared once");
                    require(adapter.handCount("A") == 5 && adapter.handCount("B") == 7 && adapter.handCount("C") == 5 && adapter.handCount("D") == 6,
                            "Opening hands: A=5, B=7 (SnakeRing), C=5, D=6 (PureWater Miracle)");
                    require(adapter.filledOrbs("C") == 1 && "Lightning".equals(adapter.firstOrbId("C"))
                            && adapter.filledOrbs("A") == 0 && adapter.filledOrbs("B") == 0 && adapter.filledOrbs("D") == 0,
                            "CrackedCore channeled 1 Lightning orb for Defect only");
                    require(adapter.findHandCardByCardId("D", "Miracle") != null, "PureWater generated Miracle for Watcher");
                    break;
                case 2: // PAUSE B/survivor
                    require(adapter.suspendedCount() == 1 && adapter.block("B") == 8 && adapter.energy("B") == 2, "B paused on Survivor discard");
                    break;
                case 3: // COMPLETE C/zap while B suspended
                    require(adapter.suspendedCount() == 1 && adapter.filledOrbs("C") == 2 && adapter.energy("C") == 2, "Defect channeled 2nd Lightning orb while B suspended");
                    break;
                case 4: // COMPLETE C/dualcast while B suspended
                    require(adapter.suspendedCount() == 1 && adapter.filledOrbs("C") == 1 && adapter.enemyHealth() == 104 && adapter.energy("C") == 1,
                            "Defect Dualcast evoked Lightning twice for 16 damage (HP=104)");
                    break;
                case 5: // COMPLETE D/Miracle while B suspended
                    require(adapter.suspendedCount() == 1 && adapter.energy("D") == 4 && adapter.exhaustCount("D") == 1 && adapter.energy("A") == 3,
                            "Watcher Miracle granted +1 energy to Watcher only and exhausted");
                    break;
                case 6: // COMPLETE D/vigilance while B suspended
                    require(adapter.suspendedCount() == 1 && adapter.energy("D") == 2 && adapter.block("D") == 8
                            && "Calm".equals(adapter.stanceId("D")) && "Neutral".equals(adapter.stanceId("A")),
                            "Watcher entered Calm with 8 block without affecting teammates");
                    break;
                case 7: // COMPLETE D/eruption while B suspended
                    require(adapter.suspendedCount() == 1 && adapter.enemyHealth() == 95 && adapter.energy("D") == 2
                            && "Wrath".equals(adapter.stanceId("D")) && "Neutral".equals(adapter.stanceId("A")) && "Neutral".equals(adapter.stanceId("C")),
                            "Watcher Eruption dealt 9, exited Calm (+2 energy), entered Wrath");
                    break;
                case 8: // COMPLETE D/strike-1 in Wrath while B suspended
                    require(adapter.suspendedCount() == 1 && adapter.enemyHealth() == 83 && adapter.energy("D") == 1,
                            "Watcher Strike in Wrath dealt doubled 12 damage (HP=83)");
                    break;
                case 9: // COMPLETE A/bash in Neutral while B suspended and D in Wrath
                    require(adapter.suspendedCount() == 1 && adapter.enemyHealth() == 75 && adapter.vulnerable() == 2 && adapter.energy("A") == 1,
                            "Ironclad Bash in Neutral dealt normal 8 damage (NOT doubled by D's Wrath) + 2 Vulnerable");
                    break;
                case 10: // COMPLETE B/survivor after resume
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("B") && adapter.discarded("B", "B/spare-1"),
                            "Silent resumed and discarded B/spare-1");
                    break;
                case 11: // COMPLETE C/END_TURN -> Defect Lightning orb passive deals 3 dmg!
                    require(adapter.ended("C") && adapter.enemyHealth() == 72 && adapter.round() == 1,
                            "Defect end-of-turn Lightning passive dealt 3 damage (HP=72)");
                    break;
                case 12: // COMPLETE D/END_TURN
                    require(adapter.ended("D") && "Wrath".equals(adapter.stanceId("D")) && adapter.round() == 1,
                            "Watcher ended turn preserving Wrath stance");
                    break;
                case 13: // COMPLETE A/END_TURN
                    require(adapter.ended("A") && adapter.round() == 1, "Ironclad ended turn");
                    break;
                case 14: // COMPLETE B/END_TURN -> enemy turn (attacks A for 3 -> A=77) -> Round 2!
                    require(adapter.round() == 2 && "A".equals(adapter.lastEnemyTarget()) && adapter.health("A") == 77
                            && adapter.health("B") == 70 && adapter.health("C") == 75 && adapter.health("D") == 72,
                            "Shared enemy turn hit A for 3 (Wrath on D did not affect A); Round 2 started");
                    require(adapter.energy("A") == 3 && adapter.energy("B") == 3 && adapter.energy("C") == 3 && adapter.energy("D") == 3,
                            "All 4 players recharged to 3 energy in Round 2");
                    require(adapter.handCount("A") == 5 && adapter.handCount("B") == 5 && adapter.handCount("C") == 5 && adapter.handCount("D") == 5,
                            "All 4 players drew 5 cards in Round 2");
                    require("Wrath".equals(adapter.stanceId("D")) && adapter.filledOrbs("C") == 1,
                            "Watcher kept Wrath and Defect kept 1 Lightning orb into Round 2");
                    break;
                case 15: // END_COMBAT
                    require(adapter.suspendedCount() == 0 && adapter.actorIdle("A") && adapter.actorIdle("B")
                            && adapter.actorIdle("C") && adapter.actorIdle("D"),
                            "All 4 classes clean at END_COMBAT");
                    break;
                default:
                    throw new IllegalStateException("Unexpected boundary: " + boundary);
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private void finish(Throwable failure) {
        done = true;
        if (root == null) {
            return;
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("runId", runId);
        result.put("artifactSha256", System.getProperty("spirecoop.artifactHash"));
        result.put("runtimeSha256", System.getProperty("spirecoop.runtimeHash"));
        result.put("status", failure == null ? "passed" : "failed");
        result.put("scope", ResumableVanillaCombatAdapter.SCOPE);
        result.put("fixture", fixture);
        result.put("checks", checks);
        result.put("gameFrames", frames);
        result.put("completedHashes", committedHashes);
        result.put("fastMode", Settings.FAST_MODE);
        result.put("networkedCombat", replayFile.isEmpty());
        result.put("networkPlayer", networkPlayer);
        result.put("networkSession", session());
        result.put("replayFile", replayFile);
        result.put("committedBoundaries", committedHashes.size());
        result.put("staleGenerationRejected", staleRejectionVerified);
        if (peer != null) {
            peer.close();
        }
        if (failure != null) {
            result.put("failure", failure.toString());
        }
        Settings.FAST_MODE = oldFast;
        try {
            Path temporary = root.resolve("result-" + runId + ".tmp");
            Files.write(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary, root.resolve("result-" + runId + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception error) {
            error.printStackTrace();
        }
    }
}
