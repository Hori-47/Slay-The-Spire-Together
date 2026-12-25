package io.spirecoop.mod;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.utils.ScreenUtils;
import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.CardLibrary;
import com.megacrit.cardcrawl.helpers.FontHelper;
import com.megacrit.cardcrawl.helpers.PotionHelper;
import com.megacrit.cardcrawl.helpers.RelicLibrary;
import com.megacrit.cardcrawl.potions.AbstractPotion;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.Command;
import io.spirecoop.core.CoopRunState;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerQueueDriver;
import io.spirecoop.core.RunEvent;
import io.spirecoop.core.VanillaContentCatalog;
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
 * Complete STS2-inspired multi-floor cooperative run controller & interactive UI.
 * Runs over ONE persistent RunPeer TCP connection from Lobby -> Shared Map Voting ->
 * Real Vanilla Multi-Queue Combat -> Post-Combat Rewards -> Rest/Shop/Treasure/Event ->
 * Act 1 Boss -> RUN_VICTORY, with full auto-verification and 2x unified offline replay.
 */
final class CoopRunArena {
    private static boolean active;

    private Path root;
    private String mode; // manual, auto, replay
    private String sessionId;
    private String localPlayer;
    private List<String> roster;
    private CoopRunState runState;
    private RunPeer peer;

    // Active combat state (created fresh on each COMBAT node from persistent runState)
    private ResumableVanillaCombatAdapter combatAdapter;
    private PlayerQueueDriver combatDriver;
    private long activeCombatId;
    private String selectedEnemyId = "enemy/0";
    private long clientCmdSeq;
    private long reportedAction;
    private int unconfirmedLocalSubmits;
    private long submittedChoiceAction;
    private boolean combatStartSent;
    private boolean combatResultSent;
    private int combatCommittedCount;
    private final Set<Long> myQueuedActions = new HashSet<Long>();
    private final Map<Long, PlayerActionQueues.Kind> combatBoundaryKinds = new LinkedHashMap<Long, PlayerActionQueues.Kind>();
    private final List<String> pendingChoiceSelections = new ArrayList<String>();
    private long pendingChoiceForAction;
    private final List<ClickButton> uiButtons = new ArrayList<ClickButton>();
    private final Map<String, AbstractCard> previewCardCache = new LinkedHashMap<String, AbstractCard>();

    private static final class ClickButton {
        final float x, y, w, h; // normalized [0..1] bottom-left coordinates
        final String label;
        final boolean enabled;
        final boolean highlighted;
        final Runnable onClick;
        String previewCardId = "";
        int previewCardUpgrades;
        String tipTitle = "";
        String tipBody = "";

        ClickButton(float x, float y, float w, float h, String label, boolean enabled, boolean highlighted, Runnable onClick) {
            this.x = x; this.y = y; this.w = w; this.h = h;
            this.label = label; this.enabled = enabled; this.highlighted = highlighted;
            this.onClick = onClick;
        }

        ClickButton withCard(String cardId, int upgrades) {
            this.previewCardId = cardId == null ? "" : cardId;
            this.previewCardUpgrades = upgrades;
            return this;
        }

        ClickButton withTip(String title, String body) {
            this.tipTitle = title == null ? "" : title;
            this.tipBody = body == null ? "" : body;
            return this;
        }
    }

    // Outer-run state
    private boolean ready, networkFinished, sentFinalReady;
    private boolean awaitingRunCommit;
    private boolean inCatchup;
    private long lastUncommittedRunSeq;
    private boolean interactiveMainMenu;
    private Runnable onInteractiveExit;
    private String inviteBanner = "";
    private String statusBanner = "";
    private String deckOverlayMode = "NONE"; // NONE, VIEW, SMITH, SHOP_REMOVE, TOKE, EVENT_REMOVE/UPGRADE/TRANSFORM/DUPLICATE
    private int pendingEventOpt = -1;
    private int deckOverlayPage;
    private boolean autoLobbySent;
    private int autoMapVotedFloor = -1;
    private int autoRoomActedFloor = -1;
    private int autoBossActedAct = -1;
    private int stopAfterAct;
    private int stopAfterFloor;
    private int targetActs = 1;
    private String loadSaveFile = "";
    private String autoBranch = "rest";
    private final List<String> committedHashes = new ArrayList<String>();
    private final List<String> checks = new ArrayList<String>();

    // Replay state
    private final List<RunWire> replayFrames = new ArrayList<RunWire>();
    private int replayCursor;
    private int replayRound;
    private final List<String> firstReplayHashes = new ArrayList<String>();
    private int replayBoundaryIdx;

    // Rendering & lifecycle
    private Texture pixel;
    private BitmapFont font;
    private boolean done, oldFast;
    private boolean capturedNeow, capturedMap, capturedCombat, capturedFinal;
    private Throwable failure;
    private int frames, finalFrames;

    static boolean isActive() { return active; }

    /** Launches an interactive co-op run directly from the STS1 Main Menu without touching vanilla saves. */
    void startInteractive(String host, int port, String session, String token, String player,
                          List<String> partyRoster, int acts, CoopRunState.MapMode mapMode, int ascension,
                          String saveFilePath, String contentHash, String inviteInfo, Runnable onExit) throws Exception {
        exitInteractive();
        this.interactiveMainMenu = true;
        this.onInteractiveExit = onExit;
        this.inviteBanner = inviteInfo == null ? "" : inviteInfo;
        this.statusBanner = "Connecting to " + host + ":" + port + " as Player " + player + "...";
        this.mode = "manual";
        this.root = null;
        this.done = false;
        this.failure = null;
        this.frames = 30;
        this.finalFrames = 0;
        this.sessionId = session;
        this.localPlayer = player;
        this.roster = new ArrayList<String>(partyRoster);
        this.targetActs = acts;
        this.stopAfterAct = 0;
        this.loadSaveFile = saveFilePath == null ? "" : saveFilePath;
        this.runState = !this.loadSaveFile.isEmpty()
                ? CoopRunState.loadSave(Files.readAllBytes(Paths.get(this.loadSaveFile)), session)
                : new CoopRunState(session, this.roster, acts, mapMode, ascension);
        this.deckOverlayMode = "NONE";
        this.deckOverlayPage = 0;
        this.combatAdapter = null;
        this.combatDriver = null;
        this.activeCombatId = 0;
        this.ready = false;
        this.networkFinished = false;
        this.sentFinalReady = false;
        this.awaitingRunCommit = false;
        this.inCatchup = false;
        this.lastUncommittedRunSeq = 0;
        this.committedHashes.clear();
        this.checks.clear();
        this.peer = new RunPeer(host, port, session, player, token, contentHash);
        active = true;
    }

    void exitInteractive() {
        if (!interactiveMainMenu && !active) { return; }
        active = false;
        interactiveMainMenu = false;
        if (peer != null) { peer.close(); peer = null; }
        runState = null;
        combatAdapter = null;
        combatDriver = null;
        failure = null;
        uiButtons.clear();
        Runnable cb = onInteractiveExit;
        onInteractiveExit = null;
        if (cb != null) { cb.run(); }
    }

    private void saveInteractiveRunAndExit() {
        if (runState == null || runState.phase() != CoopRunState.Phase.MAP_SELECT) {
            statusBanner = "Can only save at MAP_SELECT between rooms.";
            return;
        }
        try {
            Path dir = Paths.get("spirecoop-saves");
            Files.createDirectories(dir);
            String name = "coop-act" + runState.act() + "-f" + runState.floor() + "-" + System.currentTimeMillis() + ".save";
            Path out = dir.resolve(name);
            Files.write(out, runState.exportSave());
            statusBanner = "Saved to " + out.toAbsolutePath();
            exitInteractive();
        } catch (Exception err) {
            statusBanner = "Save failed: " + err.getMessage();
        }
    }

    void tick() {
        if (interactiveMainMenu) {
            if (Gdx.input != null && Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE)
                    && (failure != null || networkFinished || runState == null
                        || runState.phase() == CoopRunState.Phase.LOBBY
                        || runState.phase() == CoopRunState.Phase.RUN_VICTORY
                        || runState.phase() == CoopRunState.Phase.RUN_DEFEAT)) {
                exitInteractive();
                return;
            }
            if (Gdx.input != null && Gdx.input.isKeyJustPressed(Input.Keys.F6)
                    && runState != null && runState.phase() == CoopRunState.Phase.MAP_SELECT) {
                saveInteractiveRunAndExit();
                return;
            }
            if (failure == null && runState != null) {
                try { tickNetwork(); }
                catch (Throwable error) {
                    error.printStackTrace();
                    failure = error;
                }
            }
            return;
        }
        String prop = System.getProperty("spirecoop.coopRun");
        if (prop == null || done) { return; }
        mode = prop;
        try {
            if (++frames == 1) {
                root = IsolatedRuntime.require();
                oldFast = Settings.FAST_MODE;
                Settings.FAST_MODE = Boolean.parseBoolean(System.getProperty("spirecoop.fastMode", "false"));
            }
            if (frames < 30) { return; }
            if (runState == null) {
                initRun();
                active = true;
            }
            if ("replay".equals(mode)) {
                if (frames > 40000) { throw new IllegalStateException("Run replay frame budget exceeded"); }
                tickReplay();
            } else {
                if ("auto".equals(mode) && frames > 30000) { throw new IllegalStateException("Auto co-op run frame budget exceeded"); }
                tickNetwork();
            }
        } catch (Throwable error) {
            error.printStackTrace();
            failure = error;
        }
    }

    private void initRun() throws Exception {
        sessionId = System.getProperty("spirecoop.networkSession");
        localPlayer = System.getProperty("spirecoop.networkPlayer", "A");
        String rosterProp = System.getProperty("spirecoop.roster", "A,B");
        roster = Arrays.asList(rosterProp.split(",", -1));
        targetActs = Integer.parseInt(System.getProperty("spirecoop.targetActs", "1"));
        int ascension = Integer.parseInt(System.getProperty("spirecoop.ascension", "0"));
        CoopRunState.MapMode mapMode = "vanilla15".equalsIgnoreCase(System.getProperty("spirecoop.mapMode", "compact"))
                ? CoopRunState.MapMode.VANILLA_15 : CoopRunState.MapMode.COMPACT;
        stopAfterAct = Integer.parseInt(System.getProperty("spirecoop.stopAfterAct", "0"));
        stopAfterFloor = Integer.parseInt(System.getProperty("spirecoop.stopAfterFloor", "0"));
        loadSaveFile = System.getProperty("spirecoop.loadSaveFile", "");
        autoBranch = System.getProperty("spirecoop.autoBranch", "rest");
        runState = !loadSaveFile.isEmpty()
                ? CoopRunState.loadSave(Files.readAllBytes(Paths.get(loadSaveFile)), sessionId)
                : new CoopRunState(sessionId, roster, targetActs, mapMode, ascension);
        combatAdapter = null;
        combatDriver = null;
        activeCombatId = 0;
        awaitingRunCommit = false;
        autoLobbySent = false;
        autoMapVotedFloor = -1;
        autoRoomActedFloor = -1;
        autoBossActedAct = -1;

        if ("replay".equals(mode)) {
            if (replayFrames.isEmpty()) {
                String path = System.getProperty("spirecoop.replayFile", "");
                try (InputStream in = Files.newInputStream(Paths.get(path))) {
                    while (true) {
                        try { replayFrames.add(RunWire.read(in)); }
                        catch (EOFException eof) { break; }
                    }
                }
                if (replayFrames.isEmpty()) { throw new IllegalStateException("Empty run replay file"); }
            }
            replayCursor = 0;
            replayBoundaryIdx = 0;
            return;
        }
        peer = new RunPeer(
                Integer.parseInt(System.getProperty("spirecoop.networkPort")),
                sessionId,
                localPlayer,
                System.getProperty("spirecoop.networkToken"),
                System.getProperty("spirecoop.runtimeHash"));
    }

    private void startCombatFromRunState() {
        activeCombatId = runState.combatCounter();
        combatAdapter = new ResumableVanillaCombatAdapter(runState);
        combatDriver = new PlayerQueueDriver(sessionId, activeCombatId, roster, 4096, 512, combatAdapter);
        selectedEnemyId = combatAdapter.firstLivingEnemyId();
        clientCmdSeq = 0;
        reportedAction = 0;
        unconfirmedLocalSubmits = 0;
        submittedChoiceAction = 0;
        combatStartSent = false;
        combatResultSent = false;
        combatCommittedCount = 0;
        myQueuedActions.clear();
        combatBoundaryKinds.clear();
    }

    private void tickReplay() throws Exception {
        while (replayCursor < replayFrames.size()) {
            RunWire frame = replayFrames.get(replayCursor);
            if (frame.kind == RunWire.RUN_EVENT) {
                runState.apply(frame.runEvent);
                if (frame.runEvent.kind == RunEvent.Kind.MAP_TRAVEL && runState.phase() == CoopRunState.Phase.COMBAT) {
                    startCombatFromRunState();
                } else if (frame.runEvent.kind == RunEvent.Kind.COMBAT_RESULT) {
                    combatAdapter = null;
                    combatDriver = null;
                    if (runState.phase() == CoopRunState.Phase.COMBAT) {
                        startCombatFromRunState();
                    }
                }
                replayCursor++;
            } else if (frame.kind == RunWire.RUN_COMMITTED) {
                String actual = Checksums.sha256(runState.canonicalBytes());
                if (!actual.equals(frame.hash)) {
                    throw new IllegalStateException("Run replay hash mismatch at run seq " + frame.sequence);
                }
                recordReplayHash("R:" + frame.sequence + ":" + actual);
                replayCursor++;
                return;
            } else if (frame.kind == RunWire.COMBAT_EVENT) {
                combatDriver.submit(frame.combatEvent);
                replayCursor++;
                combatDriver.tick();
                return;
            } else if (frame.kind == RunWire.COMBAT_COMMITTED) {
                if (combatDriver.acceptedEvent() < frame.sequence) {
                    combatDriver.tick();
                    return;
                }
                String actual = Checksums.sha256(combatDriver.canonicalBytes());
                if (!actual.equals(frame.hash)) {
                    throw new IllegalStateException("Combat replay hash mismatch at combat " + frame.combatId + " seq " + frame.sequence);
                }
                recordReplayHash("C" + frame.combatId + ":" + frame.sequence + ":" + actual);
                replayCursor++;
                return;
            } else {
                throw new IllegalStateException("Unexpected frame in run replay: " + frame.kind);
            }
        }
        boolean reachedExpectedEnd = runState.phase() == CoopRunState.Phase.RUN_VICTORY
                || (stopAfterAct > 0 && runState.act() > stopAfterAct && runState.phase() == CoopRunState.Phase.MAP_SELECT)
                || (stopAfterFloor > 0 && runState.floor() >= stopAfterFloor && runState.phase() == CoopRunState.Phase.MAP_SELECT);
        if (!reachedExpectedEnd) {
            throw new IllegalStateException("Replay did not reach expected end (phase=" + runState.phase() + ", act=" + runState.act() + ", floor=" + runState.floor() + ")");
        }
        checks.add("unified run replay round " + replayRound + " passed (" + replayBoundaryIdx + " run+combat boundaries, floor=" + runState.floor() + ")");
        if (++replayRound == 2) {
            finish();
        } else {
            runState = null;
        }
    }

    private void recordReplayHash(String entry) {
        if (replayRound == 0) {
            firstReplayHashes.add(entry);
            committedHashes.add(entry);
        } else if (!firstReplayHashes.get(replayBoundaryIdx).equals(entry)) {
            throw new IllegalStateException("Second replay round diverged at index " + replayBoundaryIdx);
        }
        replayBoundaryIdx++;
    }

    private void tickNetwork() {
        RunWire msg;
        while ((msg = peer.poll()) != null) {
            switch (msg.kind) {
                case RunWire.SAVE_SNAPSHOT:
                    runState = CoopRunState.loadSave(msg.rawBytes, sessionId);
                    combatAdapter = null;
                    combatDriver = null;
                    activeCombatId = 0;
                    statusBanner = "Loaded Host co-op save (Act " + runState.act() + " Floor " + runState.floor() + ")";
                    break;
                case RunWire.CATCHUP_BEGIN:
                    inCatchup = true;
                    statusBanner = "Reconnecting & replaying co-op journal...";
                    break;
                case RunWire.CATCHUP_END:
                    inCatchup = false;
                    statusBanner = "Reconnected & synchronized!";
                    if (lastUncommittedRunSeq > 0) {
                        awaitingRunCommit = true;
                        peer.send(RunWire.runChecksum(sessionId, localPlayer, lastUncommittedRunSeq,
                                Checksums.sha256(runState.canonicalBytes())));
                        lastUncommittedRunSeq = 0;
                    }
                    break;
                case RunWire.READY:
                    if ("done".equals(msg.playerId)) {
                        networkFinished = true;
                    } else {
                        ready = true;
                        statusBanner = "";
                    }
                    break;
                case RunWire.RUN_EVENT: {
                    CoopRunState.Phase prev = runState.phase();
                    runState.apply(msg.runEvent);
                    if (msg.runEvent.kind == RunEvent.Kind.MAP_TRAVEL && runState.phase() == CoopRunState.Phase.COMBAT) {
                        startCombatFromRunState();
                    } else if (msg.runEvent.kind == RunEvent.Kind.COMBAT_RESULT) {
                        combatAdapter = null;
                        combatDriver = null;
                        if (runState.phase() == CoopRunState.Phase.COMBAT) {
                            startCombatFromRunState();
                        }
                    }
                    boolean needsChecksum = msg.runEvent.kind == RunEvent.Kind.START_RUN
                            || msg.runEvent.kind == RunEvent.Kind.MAP_TRAVEL
                            || msg.runEvent.kind == RunEvent.Kind.COMBAT_RESULT
                            || (prev != CoopRunState.Phase.MAP_SELECT && runState.phase() == CoopRunState.Phase.MAP_SELECT);
                    if (needsChecksum) {
                        if (inCatchup) {
                            lastUncommittedRunSeq = msg.runEvent.sequence;
                        } else {
                            awaitingRunCommit = true;
                            peer.send(RunWire.runChecksum(sessionId, localPlayer, msg.runEvent.sequence,
                                    Checksums.sha256(runState.canonicalBytes())));
                        }
                    }
                    break;
                }
                case RunWire.RUN_COMMITTED:
                    awaitingRunCommit = false;
                    if (lastUncommittedRunSeq == msg.sequence) { lastUncommittedRunSeq = 0; }
                    committedHashes.add("R:" + msg.sequence + ":" + msg.hash);
                    checks.add("run boundary seq " + msg.sequence + " (" + runState.phase() + " act=" + runState.act() + " floor=" + runState.floor() + ") confirmed");
                    boolean saveAndPauseBoundary = ((stopAfterAct > 0 && runState.act() > stopAfterAct)
                            || (stopAfterFloor > 0 && runState.floor() >= stopAfterFloor))
                            && runState.phase() == CoopRunState.Phase.MAP_SELECT;
                    if (!inCatchup && (runState.phase() == CoopRunState.Phase.RUN_VICTORY
                            || runState.phase() == CoopRunState.Phase.RUN_DEFEAT
                            || saveAndPauseBoundary) && !sentFinalReady) {
                        peer.send(RunWire.ready(sessionId, localPlayer));
                        sentFinalReady = true;
                    }
                    break;
                case RunWire.COMBAT_EVENT:
                    combatDriver.submit(msg.combatEvent);
                    if (inCatchup) {
                        while (combatDriver.acceptedEvent() < msg.combatEvent.sequence) { combatDriver.tick(); }
                    }
                    if (msg.combatEvent.kind == PlayerActionQueues.Kind.ENQUEUE
                            && localPlayer.equals(msg.combatEvent.command.getPlayerId())) {
                        if (unconfirmedLocalSubmits > 0) { unconfirmedLocalSubmits--; }
                        myQueuedActions.add(msg.combatEvent.action);
                    } else if (msg.combatEvent.kind == PlayerActionQueues.Kind.COMPLETE) {
                        myQueuedActions.remove(msg.combatEvent.action);
                        if (submittedChoiceAction == msg.combatEvent.action) { submittedChoiceAction = 0L; }
                    }
                    if (msg.combatEvent.kind == PlayerActionQueues.Kind.PAUSE
                            || msg.combatEvent.kind == PlayerActionQueues.Kind.COMPLETE
                            || msg.combatEvent.kind == PlayerActionQueues.Kind.END_COMBAT) {
                        combatBoundaryKinds.put(msg.combatEvent.sequence, msg.combatEvent.kind);
                    }
                    break;
                case RunWire.COMBAT_COMMITTED:
                    combatCommittedCount++;
                    committedHashes.add("C" + msg.combatId + ":" + msg.sequence + ":" + msg.hash);
                    ensureLivingTarget();
                    if (!inCatchup && combatBoundaryKinds.get(msg.sequence) == PlayerActionQueues.Kind.END_COMBAT && !combatResultSent) {
                        RunEvent res = RunEvent.combatResult(1L, activeCombatId, combatAdapter.won(), msg.hash,
                                combatAdapter.exportPlayerHp(), combatAdapter.exportPlayerPotions(),
                                combatAdapter.exportPlayerMaxHp(), combatAdapter.exportPlayerGold(),
                                combatAdapter.exportPlayerDeckSnapshots());
                        peer.send(RunWire.combatResultReport(sessionId, localPlayer, res));
                        combatResultSent = true;
                    }
                    break;
                default:
                    throw new IllegalStateException("Unexpected RunWire kind: " + msg.kind);
            }
        }

        if (networkFinished || inCatchup) { return; }

        if (ready && !sentFinalReady && !awaitingRunCommit) {
            if ("auto".equals(mode)) {
                driveAutoRun();
            } else {
                handleManualInput();
            }
        }

        if (runState.phase() == CoopRunState.Phase.COMBAT && combatDriver != null) {
            long before = combatDriver.acceptedEvent();
            combatDriver.tick();
            long after = combatDriver.acceptedEvent();
            if (after > before && combatBoundaryKinds.containsKey(after)) {
                String hash = Checksums.sha256(combatDriver.canonicalBytes());
                peer.send(RunWire.combatChecksum(sessionId, localPlayer, activeCombatId, after, hash));
                reportedAction = 0;
            }
            long act = combatDriver.activeAction();
            AsyncActionAdapter.Progress obs = combatDriver.observation();
            if (act != 0 && obs != null && reportedAction != act) {
                if (obs.getStatus() == AsyncActionAdapter.Status.WAITING_CHOICE) {
                    peer.send(RunWire.combatPauseReport(sessionId, localPlayer, activeCombatId, act, obs.getChoiceId(), obs.getOwnerId()));
                    reportedAction = act;
                } else if (obs.getStatus() == AsyncActionAdapter.Status.COMPLETE) {
                    peer.send(RunWire.combatCompleteReport(sessionId, localPlayer, activeCombatId, act, combatAdapter.finished()));
                    reportedAction = act;
                }
            }
        }
    }

    private void driveAutoRun() {
        CoopRunState.Phase phase = runState.phase();
        if (phase == CoopRunState.Phase.LOBBY) {
            if (!autoLobbySent) {
                String cls = "A".equals(localPlayer) ? "IRONCLAD"
                        : "B".equals(localPlayer) ? "THE_SILENT"
                        : "C".equals(localPlayer) ? "DEFECT" : "WATCHER";
                propose(RunEvent.selectCharacter(1, localPlayer, cls));
                propose(RunEvent.lobbyReady(1, localPlayer, true));
                autoLobbySent = true;
            }
        } else if (phase == CoopRunState.Phase.NEOW) {
            if (!capturedNeow) { return; }
            CoopRunState.PlayerProfile me = runState.player(localPlayer);
            if (!me.eventResolved && autoRoomActedFloor != 0) {
                propose(RunEvent.eventChoose(1, localPlayer, "A".equals(localPlayer) ? 0 : 1));
                propose(RunEvent.leaveRoom(1, localPlayer));
                autoRoomActedFloor = 0;
            }
        } else if (phase == CoopRunState.Phase.MAP_SELECT) {
            if (runState.mapMode() == CoopRunState.MapMode.VANILLA_15 && runState.floor() == 0 && !capturedMap) { return; }
            if (autoMapVotedFloor != runState.floor()) {
                List<String> valid = runState.validNextNodes();
                String target;
                if (valid.size() == 1 || runState.mapMode() == CoopRunState.MapMode.VANILLA_15) {
                    target = valid.get(0);
                } else if (runState.act() == 1 && "shop".equals(autoBranch)) {
                    target = runState.floor() == 1 ? "f2-shop"
                            : runState.floor() == 2 ? "f3-event" : "f4-elite";
                } else if (runState.act() == 1 && "vote4".equals(autoBranch)) {
                    // Split-vote majority test on Floor 1: A,B,D vote f2-rest while C votes f2-shop -> f2-rest wins 3-1
                    if (runState.floor() == 1) {
                        target = "C".equals(localPlayer) ? "f2-shop" : "f2-rest";
                    } else if (runState.floor() == 2) {
                        target = "f3-treasure";
                    } else {
                        target = "f4-monster";
                    }
                } else if (runState.act() == 1) {
                    target = runState.floor() == 1 ? "f2-rest"
                            : runState.floor() == 2 ? "f3-treasure" : "f4-monster";
                } else if (runState.act() == 2) {
                    target = runState.floor() == 6 ? "a2-f7-rest" : "a2-f8-treasure";
                } else {
                    target = "a3-f11-rest";
                }
                propose(RunEvent.mapVote(1, localPlayer, target));
                autoMapVotedFloor = runState.floor();
            }
        } else if (phase == CoopRunState.Phase.BOSS_REWARD) {
            if (autoBossActedAct != runState.act()) {
                propose(RunEvent.claimBossRelic(1, localPlayer, 0));
                propose(RunEvent.leaveRoom(1, localPlayer));
                autoBossActedAct = runState.act();
            }
        } else if (phase == CoopRunState.Phase.REWARDS) {
            if (autoRoomActedFloor != runState.floor()) {
                propose(RunEvent.claimGold(1, localPlayer));
                propose(RunEvent.claimCard(1, localPlayer, 0));
                propose(RunEvent.leaveRoom(1, localPlayer));
                autoRoomActedFloor = runState.floor();
            }
        } else if (phase == CoopRunState.Phase.REST) {
            if (autoRoomActedFloor != runState.floor()) {
                CoopRunState.PlayerProfile me = runState.player(localPlayer);
                CoopRunState.DeckCard upg = null;
                for (CoopRunState.DeckCard dc : me.masterDeck) {
                    if (dc.upgrades == 0 && "Bash".equals(dc.cardId)) { upg = dc; break; }
                }
                if ("A".equals(localPlayer) && upg != null) {
                    propose(RunEvent.restAction(1, localPlayer, "SMITH", upg.stableId));
                } else {
                    propose(RunEvent.restAction(1, localPlayer, "HEAL", ""));
                }
                propose(RunEvent.leaveRoom(1, localPlayer));
                autoRoomActedFloor = runState.floor();
            }
        } else if (phase == CoopRunState.Phase.TREASURE) {
            if (autoRoomActedFloor != runState.floor()) {
                propose(RunEvent.claimTreasure(1, localPlayer));
                propose(RunEvent.leaveRoom(1, localPlayer));
                autoRoomActedFloor = runState.floor();
            }
        } else if (phase == CoopRunState.Phase.SHOP) {
            if (autoRoomActedFloor != runState.floor()) {
                CoopRunState.PlayerProfile me = runState.player(localPlayer);
                if ("A".equals(localPlayer) && !me.shopOffers.isEmpty() && me.gold >= me.shopOffers.get(0).price) {
                    propose(RunEvent.shopBuy(1, localPlayer, 0));
                } else if ("B".equals(localPlayer) && me.gold >= 75 && !me.masterDeck.isEmpty()) {
                    propose(RunEvent.shopRemove(1, localPlayer, me.masterDeck.get(0).stableId));
                }
                propose(RunEvent.leaveRoom(1, localPlayer));
                autoRoomActedFloor = runState.floor();
            }
        } else if (phase == CoopRunState.Phase.EVENT) {
            if (autoRoomActedFloor != runState.floor()) {
                propose(RunEvent.eventChoose(1, localPlayer, 0));
                propose(RunEvent.leaveRoom(1, localPlayer));
                autoRoomActedFloor = runState.floor();
            }
        } else if (phase == CoopRunState.Phase.COMBAT && combatAdapter != null && combatDriver != null) {
            driveAutoCombat();
        }
    }

    private void driveAutoCombat() {
        if (!combatAdapter.started()) {
            if ("A".equals(localPlayer) && !combatStartSent) {
                peer.send(RunWire.combatCommand(new Command(sessionId, localPlayer, ++clientCmdSeq, "START_BATTLE", new byte[0])));
                combatStartSent = true;
                unconfirmedLocalSubmits++;
            }
            return;
        }
        if (combatAdapter.finished() || combatDriver.activeAction() != 0) { return; }
        if (combatAdapter.isOwnerSuspended(localPlayer)) {
            long suspendedId = combatAdapter.suspendedActionId(localPlayer);
            if (suspendedId != 0L && submittedChoiceAction != suspendedId) {
                submitCombatChoicePayload(combatAdapter.autoChoicePayload(localPlayer));
            }
            return;
        }
        if (localCombatBusy() || combatAdapter.ended(localPlayer)) { return; }
        // Stagger across players cleanly in auto mode
        int myIdx = roster.indexOf(localPlayer);
        boolean otherReady = false;
        for (int i = 0; i < roster.size(); i++) {
            if (i != myIdx && !combatAdapter.ended(roster.get(i)) && !combatAdapter.isOwnerSuspended(roster.get(i))) {
                otherReady = true;
                break;
            }
        }
        if (otherReady && (combatCommittedCount % roster.size()) != myIdx) { return; }

        ensureLivingTarget();
        for (int slot = 0; slot < combatAdapter.potionSlots(localPlayer); slot++) {
            if (combatAdapter.canUsePotion(localPlayer, slot)) {
                submitCombatPotion(slot);
                return;
            }
        }
        String cardId = combatAdapter.automaticPlayCard(localPlayer, selectedEnemyId);
        if (cardId != null) {
            submitCombatCard(cardId);
            return;
        }
        submitCombatEndTurn();
    }

    private void handleManualInput() {
        CoopRunState.Phase phase = runState.phase();
        CoopRunState.PlayerProfile me = runState.player(localPlayer);
        if (phase != CoopRunState.Phase.COMBAT) {
            if (Gdx.input.isKeyJustPressed(Input.Keys.D)) {
                deckOverlayMode = "NONE".equals(deckOverlayMode) ? "VIEW" : "NONE";
                deckOverlayPage = 0;
                return;
            }
            if (!"NONE".equals(deckOverlayMode) && Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE)) {
                deckOverlayMode = "NONE";
                return;
            }
        } else {
            deckOverlayMode = "NONE";
        }
        // Handle mouse clicks against rendered interactive UI buttons in outer rooms
        if (phase != CoopRunState.Phase.COMBAT && Gdx.input.justTouched()) {
            float mx = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
            float my = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
            for (ClickButton btn : new ArrayList<ClickButton>(uiButtons)) {
                if (btn.enabled && mx >= btn.x && mx <= btn.x + btn.w && my >= btn.y && my <= btn.y + btn.h) {
                    btn.onClick.run();
                    return;
                }
            }
        }
        if (!"NONE".equals(deckOverlayMode)) { return; }
        if (phase == CoopRunState.Phase.LOBBY) {
            if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_1)) { propose(RunEvent.selectCharacter(1, localPlayer, "IRONCLAD")); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_2)) { propose(RunEvent.selectCharacter(1, localPlayer, "THE_SILENT")); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_3)) { propose(RunEvent.selectCharacter(1, localPlayer, "DEFECT")); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_4)) { propose(RunEvent.selectCharacter(1, localPlayer, "WATCHER")); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.R) && !me.characterClass.isEmpty()) {
                propose(RunEvent.lobbyReady(1, localPlayer, !me.lobbyReady));
            }
        } else if (phase == CoopRunState.Phase.NEOW && !me.roomLeft) {
            if (!me.eventResolved) {
                if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_1)) { propose(RunEvent.eventChoose(1, localPlayer, 0)); }
                else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_2)) { propose(RunEvent.eventChoose(1, localPlayer, 1)); }
                else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_3)) { propose(RunEvent.eventChoose(1, localPlayer, 2)); }
                else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_4)) { propose(RunEvent.eventChoose(1, localPlayer, 3)); }
            } else if (Gdx.input.isKeyJustPressed(Input.Keys.E) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
                propose(RunEvent.leaveRoom(1, localPlayer));
            }
        } else if (phase == CoopRunState.Phase.MAP_SELECT) {
            List<String> valid = runState.validNextNodes();
            int[] keys = {Input.Keys.NUM_1, Input.Keys.NUM_2, Input.Keys.NUM_3,
                    Input.Keys.NUM_4, Input.Keys.NUM_5, Input.Keys.NUM_6, Input.Keys.NUM_7};
            for (int i = 0; i < valid.size() && i < keys.length; i++) {
                if (Gdx.input.isKeyJustPressed(keys[i])) {
                    propose(RunEvent.mapVote(1, localPlayer, valid.get(i)));
                    return;
                }
            }
        } else if (phase == CoopRunState.Phase.REWARDS && !me.roomLeft) {
            if (Gdx.input.isKeyJustPressed(Input.Keys.G) && !me.rewardGoldClaimed) { propose(RunEvent.claimGold(1, localPlayer)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_1) && !me.rewardCardResolved && me.rewardCardOffers.size() >= 1) { propose(RunEvent.claimCard(1, localPlayer, 0)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_2) && !me.rewardCardResolved && me.rewardCardOffers.size() >= 2) { propose(RunEvent.claimCard(1, localPlayer, 1)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_3) && !me.rewardCardResolved && me.rewardCardOffers.size() >= 3) { propose(RunEvent.claimCard(1, localPlayer, 2)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_4) && !me.rewardCardResolved && me.rewardCardOffers.size() >= 4) { propose(RunEvent.claimCard(1, localPlayer, 3)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.S) && !me.rewardCardResolved) { propose(RunEvent.claimCard(1, localPlayer, -1)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.E) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) { propose(RunEvent.leaveRoom(1, localPlayer)); }
        } else if (phase == CoopRunState.Phase.BOSS_REWARD && !me.roomLeft) {
            if (!me.bossRelicResolved) {
                if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_1)) { propose(RunEvent.claimBossRelic(1, localPlayer, 0)); }
                else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_2)) { propose(RunEvent.claimBossRelic(1, localPlayer, 1)); }
                else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_3)) { propose(RunEvent.claimBossRelic(1, localPlayer, 2)); }
                else if (Gdx.input.isKeyJustPressed(Input.Keys.S)) { propose(RunEvent.claimBossRelic(1, localPlayer, -1)); }
            } else if (Gdx.input.isKeyJustPressed(Input.Keys.E) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
                propose(RunEvent.leaveRoom(1, localPlayer));
            }
        } else if (phase == CoopRunState.Phase.REST && !me.roomLeft) {
            if (!me.restActionTaken) {
                if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_1) && !me.relics.contains("Coffee Dripper")) {
                    propose(RunEvent.restAction(1, localPlayer, "HEAL", ""));
                } else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_2) && !me.relics.contains("Fusion Hammer")) {
                    deckOverlayMode = "SMITH"; deckOverlayPage = 0;
                } else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_3) && !me.rubyKey) {
                    propose(RunEvent.restAction(1, localPlayer, "RECALL", ""));
                } else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_4) && me.relics.contains("Peace Pipe") && !me.masterDeck.isEmpty()) {
                    deckOverlayMode = "TOKE"; deckOverlayPage = 0;
                } else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_5) && me.relics.contains("Shovel")) {
                    propose(RunEvent.restAction(1, localPlayer, "DIG", ""));
                }
            } else if (Gdx.input.isKeyJustPressed(Input.Keys.E) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
                propose(RunEvent.leaveRoom(1, localPlayer));
            }
        } else if (phase == CoopRunState.Phase.SHOP && !me.roomLeft) {
            int remCost = runState.shopRemovalCost(me);
            if (Gdx.input.isKeyJustPressed(Input.Keys.R) && !me.shopRemovalUsed && me.gold >= remCost && !me.masterDeck.isEmpty()) {
                deckOverlayMode = "SHOP_REMOVE"; deckOverlayPage = 0;
            } else if (Gdx.input.isKeyJustPressed(Input.Keys.E) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
                propose(RunEvent.leaveRoom(1, localPlayer));
            }
        } else if (phase == CoopRunState.Phase.TREASURE && !me.roomLeft) {
            if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_1) && !me.treasureClaimed) { propose(RunEvent.claimTreasure(1, localPlayer)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_2) && !me.treasureClaimed && !me.sapphireKey) { propose(RunEvent.claimSapphireKey(1, localPlayer)); }
            else if (Gdx.input.isKeyJustPressed(Input.Keys.E) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) { propose(RunEvent.leaveRoom(1, localPlayer)); }
        } else if (phase == CoopRunState.Phase.EVENT && !me.roomLeft) {
            if (!me.eventResolved) {
                int opt = Gdx.input.isKeyJustPressed(Input.Keys.NUM_1) ? 0
                        : Gdx.input.isKeyJustPressed(Input.Keys.NUM_2) ? 1
                        : Gdx.input.isKeyJustPressed(Input.Keys.NUM_3) ? 2 : -1;
                if (opt >= 0) {
                    String pickKind = eventOptionCardPickerKind(me.currentEventId, opt);
                    if (!pickKind.isEmpty() && canPickForEvent(me, pickKind)) {
                        pendingEventOpt = opt;
                        deckOverlayMode = "EVENT_" + pickKind;
                        deckOverlayPage = 0;
                    } else {
                        propose(RunEvent.eventChoose(1, localPlayer, opt));
                    }
                }
            } else if (Gdx.input.isKeyJustPressed(Input.Keys.E) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
                propose(RunEvent.leaveRoom(1, localPlayer));
            }
        } else if (phase == CoopRunState.Phase.COMBAT && combatAdapter != null) {
            if (!combatAdapter.started()) {
                if ("A".equals(localPlayer) && !combatStartSent) {
                    peer.send(RunWire.combatCommand(new Command(sessionId, localPlayer, ++clientCmdSeq, "START_BATTLE", new byte[0])));
                    combatStartSent = true;
                    unconfirmedLocalSubmits++;
                }
                return;
            }
            handleManualCombatInput();
        }
    }

    private void handleManualCombatInput() {
        if (combatAdapter.finished()) { return; }
        if (Gdx.input.isKeyJustPressed(Input.Keys.TAB)) { cycleTarget(); return; }
        boolean choosing = combatAdapter.isOwnerSuspended(localPlayer);
        if (!choosing) {
            pendingChoiceSelections.clear();
            pendingChoiceForAction = 0L;
            if (localCombatBusy()) { return; }
        } else {
            long actId = combatAdapter.suspendedActionId(localPlayer);
            if (submittedChoiceAction == actId) { return; }
            if (pendingChoiceForAction != actId) {
                pendingChoiceForAction = actId;
                pendingChoiceSelections.clear();
            }
            handleChoiceInput();
            return;
        }
        List<String> cards = combatAdapter.handIds(localPlayer);
        int[] keys = {Input.Keys.NUM_1, Input.Keys.NUM_2, Input.Keys.NUM_3, Input.Keys.NUM_4, Input.Keys.NUM_5,
                Input.Keys.NUM_6, Input.Keys.NUM_7, Input.Keys.NUM_8, Input.Keys.NUM_9, Input.Keys.NUM_0};
        for (int i = 0; i < cards.size() && i < keys.length; i++) {
            if (Gdx.input.isKeyJustPressed(keys[i])) {
                submitCombatCard(cards.get(i));
                return;
            }
        }
        if (!combatAdapter.ended(localPlayer)) {
            int[] pKeys = {Input.Keys.F1, Input.Keys.F2, Input.Keys.F3, Input.Keys.F4, Input.Keys.F5};
            for (int s = 0; s < Math.min(5, combatAdapter.potionSlots(localPlayer)); s++) {
                if (Gdx.input.isKeyJustPressed(pKeys[s]) && combatAdapter.canUsePotion(localPlayer, s)) {
                    submitCombatPotion(s);
                    return;
                }
            }
            if (Gdx.input.isKeyJustPressed(Input.Keys.E)) { submitCombatEndTurn(); return; }
        }
        if (Gdx.input.justTouched()) {
            float x = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
            float y = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
            if (!combatAdapter.ended(localPlayer) && x > 0.83f && x < 0.96f && y > 0.34f && y < 0.42f) {
                submitCombatEndTurn();
                return;
            }
            if (!combatAdapter.ended(localPlayer) && y > 0.84f && y < 0.90f) {
                int potSlots = Math.min(5, combatAdapter.potionSlots(localPlayer));
                float potW = potSlots > 3 ? 0.095f : 0.11f;
                float potStep = potSlots > 3 ? 0.10f : 0.12f;
                for (int slot = 0; slot < potSlots; slot++) {
                    float px = 0.42f + slot * potStep;
                    if (x >= px && x <= px + potW && combatAdapter.canUsePotion(localPlayer, slot)) {
                        submitCombatPotion(slot);
                        return;
                    }
                }
            }
            if (y > 0.44f && y < 0.72f && x > 0.56f) {
                List<String> eIds = combatAdapter.enemyIds();
                for (int i = 0; i < eIds.size(); i++) {
                    float ex = 0.64f + i * 0.17f;
                    if (Math.abs(x - ex) < 0.08f && combatAdapter.enemyAlive(eIds.get(i))) {
                        selectedEnemyId = eIds.get(i);
                        return;
                    }
                }
            }
            if (y > 0.05f && y < 0.33f && !cards.isEmpty()) {
                float spacing = cards.size() > 6 ? 0.095f : 0.125f;
                for (int i = 0; i < cards.size(); i++) {
                    float cx = 0.5f + (i - (cards.size() - 1) / 2.0f) * spacing;
                    if (Math.abs(x - cx) < spacing * 0.48f) {
                        submitCombatCard(cards.get(i));
                        return;
                    }
                }
            }
        }
    }

    private void handleChoiceInput() {
        List<String> opts = combatAdapter.choiceOptionIds(localPlayer);
        int minReq = combatAdapter.choiceRequiredMin(localPlayer);
        int maxReq = combatAdapter.choiceMaxCount(localPlayer);
        boolean canZero = combatAdapter.choiceCanPickZero(localPlayer);
        boolean singleInstant = (minReq == 1 && maxReq == 1 && !canZero);

        if (Gdx.input.justTouched()) {
            float mx = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
            float my = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
            for (ClickButton btn : new ArrayList<ClickButton>(uiButtons)) {
                if (btn.enabled && mx >= btn.x && mx <= btn.x + btn.w && my >= btn.y && my <= btn.y + btn.h) {
                    btn.onClick.run();
                    return;
                }
            }
        }
        int[] keys = {Input.Keys.NUM_1, Input.Keys.NUM_2, Input.Keys.NUM_3, Input.Keys.NUM_4, Input.Keys.NUM_5,
                Input.Keys.NUM_6, Input.Keys.NUM_7, Input.Keys.NUM_8, Input.Keys.NUM_9, Input.Keys.NUM_0};
        for (int i = 0; i < opts.size() && i < keys.length; i++) {
            if (Gdx.input.isKeyJustPressed(keys[i])) {
                toggleOrSubmitChoiceOption(opts.get(i), singleInstant, maxReq);
                return;
            }
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.ENTER) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
            if (pendingChoiceSelections.size() >= minReq) {
                confirmPendingChoice();
            }
        } else if (canZero && Gdx.input.isKeyJustPressed(Input.Keys.S)) {
            submitCombatChoicePayload(ResumableVanillaCombatAdapter.cardPayload("NONE"));
        }
    }

    private void toggleOrSubmitChoiceOption(String optionId, boolean singleInstant, int maxReq) {
        if (singleInstant) {
            submitCombatChoicePayload(ResumableVanillaCombatAdapter.cardPayload(optionId));
            return;
        }
        if (pendingChoiceSelections.contains(optionId)) {
            pendingChoiceSelections.remove(optionId);
        } else if (pendingChoiceSelections.size() < maxReq) {
            pendingChoiceSelections.add(optionId);
        }
    }

    private void confirmPendingChoice() {
        if (pendingChoiceSelections.isEmpty()) {
            submitCombatChoicePayload(ResumableVanillaCombatAdapter.cardPayload("NONE"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pendingChoiceSelections.size(); i++) {
            if (i > 0) { sb.append(','); }
            sb.append(pendingChoiceSelections.get(i));
        }
        submitCombatChoicePayload(ResumableVanillaCombatAdapter.cardPayload(sb.toString()));
    }

    private void propose(RunEvent ev) {
        peer.send(RunWire.runPropose(sessionId, localPlayer, ev));
    }

    private boolean localCombatBusy() {
        return unconfirmedLocalSubmits > 0 || !myQueuedActions.isEmpty();
    }

    private void ensureLivingTarget() {
        if (combatAdapter != null && !combatAdapter.enemyAlive(selectedEnemyId)) {
            selectedEnemyId = combatAdapter.firstLivingEnemyId();
        }
    }

    private void cycleTarget() {
        List<String> ids = combatAdapter.enemyIds();
        int start = Math.max(0, ids.indexOf(selectedEnemyId));
        for (int i = 1; i <= ids.size(); i++) {
            String cand = ids.get((start + i) % ids.size());
            if (combatAdapter.enemyAlive(cand)) { selectedEnemyId = cand; return; }
        }
    }

    private void submitCombatCard(String cardId) {
        ensureLivingTarget();
        String target = combatAdapter.cardNeedsTarget(localPlayer, cardId) ? selectedEnemyId : "";
        if (!combatAdapter.canPlay(localPlayer, cardId, target)) { return; }
        peer.send(RunWire.combatCommand(new Command(sessionId, localPlayer, ++clientCmdSeq,
                "PLAY_CARD", combatAdapter.playPayload(localPlayer, cardId, target))));
        unconfirmedLocalSubmits++;
    }

    private void submitCombatPotion(int slot) {
        ensureLivingTarget();
        if (!combatAdapter.canUsePotion(localPlayer, slot)) { return; }
        String target = combatAdapter.potionNeedsTarget(localPlayer, slot) ? selectedEnemyId : "";
        peer.send(RunWire.combatCommand(new Command(sessionId, localPlayer, ++clientCmdSeq,
                "USE_POTION", combatAdapter.potionPayload(localPlayer, slot, target))));
        unconfirmedLocalSubmits++;
    }

    private void submitCombatChoicePayload(byte[] payload) {
        long actId = combatAdapter.suspendedActionId(localPlayer);
        long choiceId = combatAdapter.suspendedChoiceId(localPlayer);
        if (actId == 0L || choiceId == 0L || submittedChoiceAction == actId) { return; }
        peer.send(RunWire.combatChoice(new PlayerChoice(sessionId, localPlayer, actId, choiceId, payload)));
        submittedChoiceAction = actId;
        pendingChoiceSelections.clear();
    }

    private void submitCombatEndTurn() {
        if (combatAdapter.ended(localPlayer) || combatAdapter.isOwnerSuspended(localPlayer)) { return; }
        peer.send(RunWire.combatCommand(new Command(sessionId, localPlayer, ++clientCmdSeq, "END_TURN", new byte[0])));
        unconfirmedLocalSubmits++;
    }

    void render(SpriteBatch batch) {
        if ((!interactiveMainMenu && root == null) || done || (runState == null && failure == null)) { return; }
        try {
            ensureGraphics();
            float w = Settings.WIDTH, h = Settings.HEIGHT;
            batch.setColor(new Color(0.025f, 0.035f, 0.06f, 1));
            batch.draw(pixel, 0, 0, w, h);
            batch.setColor(Color.WHITE);

            if (runState != null) {
                CoopRunState.Phase phase = runState.phase();
                text(batch, "Spire Co-op Run  |  Act " + runState.act() + "/" + runState.targetActs()
                        + " Floor " + runState.floor() + " (" + runState.mapMode()
                        + (runState.ascensionLevel() > 0 ? " A" + runState.ascensionLevel() : "") + ")"
                        + "  |  Phase: " + phase + "  |  Player " + localPlayer,
                        w * 0.04f, h * 0.96f, new Color(0.95f, 0.78f, 0.4f, 1));
                text(batch, "Synced: " + committedHashes.size(), w * 0.85f, h * 0.96f, Color.LIGHT_GRAY);

                if (phase == CoopRunState.Phase.COMBAT && combatAdapter != null) {
                    renderCombat(batch, w, h);
                    if (!interactiveMainMenu && !capturedCombat && combatAdapter.started() && runState.floor() == 4) {
                        capture(batch, "coop-run-floor4-combat.png");
                        capturedCombat = true;
                    }
                } else {
                    renderOuterRoom(batch, w, h, phase);
                    if (!interactiveMainMenu && !capturedNeow && phase == CoopRunState.Phase.NEOW) {
                        capture(batch, "coop-run-neow.png");
                        capturedNeow = true;
                    }
                    if (!interactiveMainMenu && !capturedMap && phase == CoopRunState.Phase.MAP_SELECT && runState.floor() <= 1) {
                        capture(batch, runState.mapMode() == CoopRunState.MapMode.VANILLA_15 ? "coop-run-7col-map.png" : "coop-run-map.png");
                        capturedMap = true;
                    }
                }
            }
            if (interactiveMainMenu) {
                if (!inviteBanner.isEmpty() && runState != null && runState.phase() == CoopRunState.Phase.LOBBY) {
                    text(batch, "Room Invite (copied to clipboard): " + inviteBanner, w * 0.04f, h * 0.075f, new Color(0.6f, 0.9f, 1, 1));
                }
                if (!statusBanner.isEmpty()) {
                    text(batch, statusBanner, w * 0.04f, h * 0.045f, Color.GOLD);
                }
            }
            if (failure != null) {
                text(batch, "RUN ERROR: " + failure.getMessage() + (interactiveMainMenu ? "  (Press ESC to return)" : ""),
                        w * 0.04f, h * 0.12f, Color.SALMON);
            }
            if (!interactiveMainMenu && (failure != null || (networkFinished && ++finalFrames >= 15))) {
                if (!capturedFinal) {
                    capture(batch, "coop-run-final.png");
                    capturedFinal = true;
                }
                finish();
            }
        } catch (Throwable error) {
            error.printStackTrace();
            failure = error;
            if (!interactiveMainMenu) { finish(); }
        } finally {
            batch.setColor(Color.WHITE);
        }
    }

    private void renderOuterRoom(SpriteBatch batch, float w, float h, CoopRunState.Phase phase) {
        uiButtons.clear();
        batch.setColor(new Color(0.07f, 0.10f, 0.16f, 1));
        batch.draw(pixel, w * 0.04f, h * 0.10f, w * 0.92f, h * 0.81f);
        batch.setColor(Color.WHITE);

        // Party bar (scales cleanly for 2-4 players)
        float stepY = roster.size() > 2 ? 0.036f : 0.045f;
        float y = h * 0.88f;
        for (String pid : roster) {
            CoopRunState.PlayerProfile p = runState.player(pid);
            int upg = 0;
            for (CoopRunState.DeckCard dc : p.masterDeck) { if (dc.upgrades > 0) { upg++; } }
            String extra = phase == CoopRunState.Phase.LOBBY ? (p.lobbyReady ? " [READY]" : " [...]")
                    : phase == CoopRunState.Phase.MAP_SELECT ? (p.votedNodeId.isEmpty() ? "" : " -> " + p.votedNodeId)
                    : (p.roomLeft ? " [DONE]" : "");
            String keyTag = runState.targetActs() >= 4
                    ? ("  Keys:[" + (p.rubyKey ? "R" : "-") + (p.sapphireKey ? "S" : "-") + (p.emeraldKey ? "E" : "-") + "]")
                    : "";
            String info = pid + " [" + (p.characterClass.isEmpty() ? "UNSELECTED" : p.characterClass) + "]"
                    + "  HP:" + p.currentHp + "/" + p.maxHp
                    + "  E:" + p.energyMaster
                    + "  Gold:" + p.gold
                    + "  Deck:" + p.masterDeck.size() + "(+" + upg + ")"
                    + "  Relics:" + p.relics.size() + keyTag + extra;
            text(batch, info, w * 0.06f, y, pid.equals(localPlayer) ? new Color(0.6f, 0.95f, 0.7f, 1) : Color.WHITE);
            y -= h * stepY;
        }

        final CoopRunState.PlayerProfile me = runState.player(localPlayer);
        if (!"NONE".equals(deckOverlayMode)) {
            renderDeckOverlay(batch, w, h, me);
            return;
        }
        float cy = h * 0.67f;
        if (phase == CoopRunState.Phase.LOBBY) {
            text(batch, "CO-OP LOBBY  |  Click or press [1-4] to choose class, then click READY [R]:", w * 0.06f, cy, new Color(0.55f, 0.85f, 1, 1));
            final String[] classes = {"IRONCLAD", "THE_SILENT", "DEFECT", "WATCHER"};
            final String[] labels = {"[1] Ironclad", "[2] Silent", "[3] Defect", "[4] Watcher"};
            for (int i = 0; i < classes.length; i++) {
                final String cls = classes[i];
                addButton(0.06f + i * 0.22f, 0.50f, 0.20f, 0.09f, labels[i], true, cls.equals(me.characterClass),
                        new Runnable() { @Override public void run() { propose(RunEvent.selectCharacter(1, localPlayer, cls)); } });
            }
            addButton(0.06f, 0.34f, 0.28f, 0.09f, me.lobbyReady ? "[R] Cancel Ready" : "[R] Ready Up!",
                    !me.characterClass.isEmpty(), me.lobbyReady,
                    new Runnable() { @Override public void run() { propose(RunEvent.lobbyReady(1, localPlayer, !me.lobbyReady)); } });
        } else if (phase == CoopRunState.Phase.NEOW) {
            text(batch, "NEOW'S BLESSING (Floor 0)  |  Choose your starting blessing independently, then Proceed:",
                    w * 0.06f, cy, new Color(0.55f, 0.90f, 1.0f, 1));
            addButton(0.06f, 0.54f, 0.72f, 0.072f, "[1] Gain +8 Max HP (and heal 8 HP)", !me.roomLeft && !me.eventResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.eventChoose(1, localPlayer, 0)); } });
            addButton(0.06f, 0.455f, 0.72f, 0.072f, "[2] Gain 100 Gold", !me.roomLeft && !me.eventResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.eventChoose(1, localPlayer, 1)); } });
            addButton(0.06f, 0.37f, 0.72f, 0.072f, "[3] Obtain a Random Relic", !me.roomLeft && !me.eventResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.eventChoose(1, localPlayer, 2)); } });
            addButton(0.06f, 0.285f, 0.72f, 0.072f, "[4] Boss Swap: Replace Starter Relic with a Random Boss Relic",
                    !me.roomLeft && !me.eventResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.eventChoose(1, localPlayer, 3)); } });
            addButton(0.70f, 0.19f, 0.22f, 0.075f, me.roomLeft ? "Waiting..." : "[E] Enter Spire",
                    !me.roomLeft && me.eventResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.leaveRoom(1, localPlayer)); } });
        } else if (phase == CoopRunState.Phase.MAP_SELECT) {
            String keyNotice = runState.targetActs() >= 4
                    ? (runState.allPlayersHaveAllKeys() ? "  [ACT 4 UNLOCKED]" : "  [Act 4 needs ALL players to collect R+S+E keys!]")
                    : "";
            List<String> valid = runState.validNextNodes();
            int count = valid.size();
            text(batch, "SHARED MAP VOTE  |  Click or press [1-" + Math.max(1, count) + "] to vote:" + keyNotice,
                    w * 0.06f, cy, new Color(0.55f, 0.85f, 1, 1));
            boolean sevenCol = runState.mapMode() == CoopRunState.MapMode.VANILLA_15 && runState.act() < 4;
            float btnH = count <= 3 ? 0.085f : Math.min(0.072f, (0.40f / count) * 0.84f);
            float step = count <= 3 ? 0.11f : (0.40f / count);
            float startY = count <= 3 ? 0.53f : (0.62f - btnH);
            for (int i = 0; i < count; i++) {
                final String nodeId = valid.get(i);
                CoopRunState.MapNode node = runState.node(nodeId);
                StringBuilder voters = new StringBuilder();
                for (String pid : roster) {
                    if (nodeId.equals(runState.player(pid).votedNodeId)) {
                        if (voters.length() > 0) { voters.append(','); }
                        voters.append(pid);
                    }
                }
                String colTag = sevenCol && node.kind != CoopRunState.RoomKind.BOSS ? (" (Col " + (node.col + 1) + ")") : "";
                String voteTag = voters.length() == 0 ? "" : (" (Votes:" + voters + ")");
                String burnTag = node.burningElite ? " [BURNING ELITE - EMERALD KEY]" : "";
                addButton(0.06f, startY - i * step, 0.52f, btnH,
                        "[" + (i + 1) + "] F" + node.floor + " " + node.kind + colTag + burnTag + voteTag,
                        true, nodeId.equals(me.votedNodeId),
                        new Runnable() { @Override public void run() { propose(RunEvent.mapVote(1, localPlayer, nodeId)); } });
            }
            renderMiniActMap(batch, w, h);
        } else if (phase == CoopRunState.Phase.REWARDS) {
            text(batch, "POST-COMBAT REWARDS  |  Hover any card/relic/potion to inspect, then Leave:", w * 0.06f, cy, new Color(0.95f, 0.85f, 0.4f, 1));
            addButton(0.06f, 0.54f, 0.22f, 0.075f,
                    me.rewardGoldClaimed ? "[G] Gold Claimed" : ("[G] +" + me.rewardGold + "g" + (me.relics.contains("Ectoplasm") ? " (Ectoplasm)" : "")),
                    !me.roomLeft && !me.rewardGoldClaimed, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.claimGold(1, localPlayer)); } });
            if (!me.rewardPotion.isEmpty()) {
                boolean hasSlot = me.potions.contains("Potion Slot") && !me.relics.contains("Sozu");
                addButton(0.29f, 0.54f, 0.28f, 0.075f,
                        me.rewardPotionResolved ? "Potion Resolved" : (potionLabel(me.rewardPotion) + (hasSlot ? "" : " (Blocked/Full)")),
                        !me.roomLeft && !me.rewardPotionResolved && hasSlot, false,
                        new Runnable() { @Override public void run() { propose(RunEvent.claimPotion(1, localPlayer, true)); } })
                        .withTip(potionLabel(me.rewardPotion), potionDesc(me.rewardPotion));
            }
            if (!me.rewardRelic.isEmpty()) {
                addButton(0.58f, 0.54f, 0.28f, 0.075f,
                        me.rewardRelicResolved ? "Relic Claimed" : (relicLabel(me.rewardRelic) + (me.relics.contains("Black Star") ? " (+1)" : "")),
                        !me.roomLeft && !me.rewardRelicResolved, false,
                        new Runnable() { @Override public void run() { propose(RunEvent.claimRelicReward(1, localPlayer, true)); } })
                        .withTip(relicLabel(me.rewardRelic), relicDesc(me.rewardRelic));
            }
            int offers = me.rewardCardOffers.size();
            float cardW = offers > 3 ? 0.165f : 0.22f;
            float cardStep = offers > 3 ? 0.175f : 0.235f;
            for (int i = 0; i < offers; i++) {
                final int idx = i;
                String cid = me.rewardCardOffers.get(i);
                addButton(0.06f + i * cardStep, 0.40f, cardW, 0.09f,
                        "[" + (i + 1) + "] " + cardLabel(cid, 0),
                        !me.roomLeft && !me.rewardCardResolved, false,
                        new Runnable() { @Override public void run() { propose(RunEvent.claimCard(1, localPlayer, idx)); } })
                        .withCard(cid, 0);
            }
            String skipLabel = me.relics.contains("Singing Bowl") ? "[S] Singing Bowl (+2 Max HP)" : "[S] Skip Card";
            addButton(0.06f, 0.24f, 0.28f, 0.08f, skipLabel, !me.roomLeft && !me.rewardCardResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.claimCard(1, localPlayer, -1)); } });
            addButton(0.50f, 0.24f, 0.22f, 0.08f, me.roomLeft ? "Waiting..." : "[E] Leave Room", !me.roomLeft, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.leaveRoom(1, localPlayer)); } });
        } else if (phase == CoopRunState.Phase.BOSS_REWARD) {
            text(batch, "ACT " + runState.act() + " BOSS RELIC  |  Hover to read effect, pick one, then Advance:", w * 0.06f, cy, new Color(1.0f, 0.78f, 0.35f, 1));
            for (int i = 0; i < me.bossRelicOffers.size(); i++) {
                final int idx = i;
                String rid = me.bossRelicOffers.get(i);
                addButton(0.06f + i * 0.29f, 0.46f, 0.27f, 0.10f,
                        "[" + (i + 1) + "] " + relicLabel(rid),
                        !me.roomLeft && !me.bossRelicResolved, false,
                        new Runnable() { @Override public void run() { propose(RunEvent.claimBossRelic(1, localPlayer, idx)); } })
                        .withTip(relicLabel(rid), relicDesc(rid));
            }
            addButton(0.06f, 0.28f, 0.20f, 0.08f, "[S] Skip Relic", !me.roomLeft && !me.bossRelicResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.claimBossRelic(1, localPlayer, -1)); } });
            addButton(0.66f, 0.28f, 0.26f, 0.08f, me.roomLeft ? "Waiting..." : "[E] Advance Act",
                    !me.roomLeft && me.bossRelicResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.leaveRoom(1, localPlayer)); } });
        } else if (phase == CoopRunState.Phase.REST) {
            text(batch, "REST SITE  |  Choose an action (Relic modifiers active):", w * 0.06f, cy, new Color(0.95f, 0.65f, 0.35f, 1));
            boolean noHeal = me.relics.contains("Coffee Dripper");
            boolean noSmith = me.relics.contains("Fusion Hammer");
            int healAmt = (int) Math.floor(me.maxHp * 0.30) + (me.relics.contains("Regal Pillow") ? 15 : 0);
            addButton(0.06f, 0.50f, 0.27f, 0.085f, noHeal ? "Rest Blocked (Dripper)" : ("[1] Rest (+" + healAmt + " HP)"),
                    !me.roomLeft && !me.restActionTaken && !noHeal, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.restAction(1, localPlayer, "HEAL", "")); } });
            boolean hasUpg = false;
            for (CoopRunState.DeckCard dc : me.masterDeck) { if (dc.upgrades == 0) { hasUpg = true; break; } }
            addButton(0.35f, 0.50f, 0.27f, 0.085f, noSmith ? "Smith Blocked (Hammer)" : "[2] Smith (Pick Card)",
                    !me.roomLeft && !me.restActionTaken && hasUpg && !noSmith, false,
                    new Runnable() { @Override public void run() { deckOverlayMode = "SMITH"; deckOverlayPage = 0; } });
            addButton(0.64f, 0.50f, 0.28f, 0.085f, me.rubyKey ? "Ruby Key Owned" : "[3] Recall (Ruby Key)",
                    !me.roomLeft && !me.restActionTaken && !me.rubyKey, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.restAction(1, localPlayer, "RECALL", "")); } });
            if (me.relics.contains("Peace Pipe")) {
                addButton(0.06f, 0.39f, 0.27f, 0.08f, "[4] Toke (Remove Card)",
                        !me.roomLeft && !me.restActionTaken && !me.masterDeck.isEmpty(), false,
                        new Runnable() { @Override public void run() { deckOverlayMode = "TOKE"; deckOverlayPage = 0; } });
            }
            if (me.relics.contains("Shovel")) {
                addButton(0.35f, 0.39f, 0.27f, 0.08f, "[5] Dig (Gain Relic)",
                        !me.roomLeft && !me.restActionTaken, false,
                        new Runnable() { @Override public void run() { propose(RunEvent.restAction(1, localPlayer, "DIG", "")); } });
            }
            addButton(0.70f, 0.26f, 0.22f, 0.08f, me.roomLeft ? "Waiting..." : "[E] Leave",
                    !me.roomLeft && me.restActionTaken, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.leaveRoom(1, localPlayer)); } });
        } else if (phase == CoopRunState.Phase.SHOP) {
            int remCost = runState.shopRemovalCost(me);
            text(batch, "MERCHANT SHOP  |  Gold: " + me.gold + "g  |  Hover items to inspect card/relic/potion details:", w * 0.06f, cy, new Color(0.55f, 0.95f, 0.75f, 1));
            int cols = 3;
            for (int i = 0; i < me.shopOffers.size() && i < 13; i++) {
                final int idx = i;
                CoopRunState.ShopOffer o = me.shopOffers.get(i);
                int col = i % cols, row = i / cols;
                boolean canAfford = !me.roomLeft && !o.sold && me.gold >= o.price
                        && (!"POTION".equals(o.kind) || (me.potions.contains("Potion Slot") && !me.relics.contains("Sozu")));
                String niceName = "CARD".equals(o.kind) ? cardLabel(o.itemId, 0)
                        : "RELIC".equals(o.kind) ? relicLabel(o.itemId) : potionLabel(o.itemId);
                ClickButton btn = addButton(0.06f + col * 0.23f, 0.575f - row * 0.068f, 0.22f, 0.060f,
                        o.kind.charAt(0) + ":" + niceName + " (" + o.price + "g)" + (o.sold ? " SOLD" : ""),
                        canAfford, false,
                        new Runnable() { @Override public void run() { propose(RunEvent.shopBuy(1, localPlayer, idx)); } });
                if ("CARD".equals(o.kind)) { btn.withCard(o.itemId, 0); }
                else if ("RELIC".equals(o.kind)) { btn.withTip(relicLabel(o.itemId), relicDesc(o.itemId)); }
                else { btn.withTip(potionLabel(o.itemId), potionDesc(o.itemId)); }
            }
            addButton(0.06f, 0.20f, 0.34f, 0.075f, "[R] Remove Card (" + remCost + "g)",
                    !me.roomLeft && !me.shopRemovalUsed && me.gold >= remCost && !me.masterDeck.isEmpty(), false,
                    new Runnable() { @Override public void run() { deckOverlayMode = "SHOP_REMOVE"; deckOverlayPage = 0; } });
            addButton(0.50f, 0.20f, 0.22f, 0.075f, me.roomLeft ? "Waiting..." : "[E] Leave Shop", !me.roomLeft, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.leaveRoom(1, localPlayer)); } });
        } else if (phase == CoopRunState.Phase.TREASURE) {
            String curseWarn = me.relics.contains("Cursed Key") ? "  [Cursed Key: Opening adds a Curse!]" : "";
            text(batch, "TREASURE CHEST  |  Take Relic or forfeit for Sapphire Key (+35g):" + curseWarn, w * 0.06f, cy, new Color(0.95f, 0.85f, 0.4f, 1));
            addButton(0.06f, 0.46f, 0.42f, 0.10f,
                    me.treasureClaimed ? "Chest Resolved" : "[1] Take Relic: " + relicLabel(me.treasureRelic) + " + 35g",
                    !me.roomLeft && !me.treasureClaimed, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.claimTreasure(1, localPlayer)); } })
                    .withTip(relicLabel(me.treasureRelic), relicDesc(me.treasureRelic));
            addButton(0.51f, 0.46f, 0.40f, 0.10f,
                    me.sapphireKey ? "Sapphire Key Owned" : "[2] Take Sapphire Key (+35g)",
                    !me.roomLeft && !me.treasureClaimed && !me.sapphireKey, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.claimSapphireKey(1, localPlayer)); } });
            addButton(0.70f, 0.28f, 0.22f, 0.08f, me.roomLeft ? "Waiting..." : "[E] Leave", !me.roomLeft, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.leaveRoom(1, localPlayer)); } });
        } else if (phase == CoopRunState.Phase.EVENT) {
            VanillaContentCatalog.VanillaEventDef ev = VanillaContentCatalog.eventById(me.currentEventId);
            final String evId = me.currentEventId;
            String title = ev != null ? ("EVENT: " + ev.title) : "SHRINE EVENT";
            String[] opts = {
                    ev != null ? ("[1] " + ev.opt0) : "[1] Heal 15 HP",
                    ev != null ? ("[2] " + ev.opt1) : "[2] Gain 50 Gold",
                    ev != null ? ("[3] " + ev.opt2) : "[3] Upgrade Card"
            };
            text(batch, title, w * 0.06f, cy, new Color(0.75f, 0.65f, 1.0f, 1));
            for (int oi = 0; oi < 3; oi++) {
                final int optIdx = oi;
                final String pickKind = eventOptionCardPickerKind(evId, optIdx);
                addButton(0.06f, 0.52f - oi * 0.09f, 0.86f, 0.075f, opts[oi], !me.roomLeft && !me.eventResolved, false,
                        new Runnable() {
                            @Override public void run() {
                                if (!pickKind.isEmpty() && canPickForEvent(me, pickKind)) {
                                    pendingEventOpt = optIdx;
                                    deckOverlayMode = "EVENT_" + pickKind;
                                    deckOverlayPage = 0;
                                } else {
                                    propose(RunEvent.eventChoose(1, localPlayer, optIdx));
                                }
                            }
                        });
            }
            addButton(0.70f, 0.22f, 0.22f, 0.08f, me.roomLeft ? "Waiting..." : "[E] Leave",
                    !me.roomLeft && me.eventResolved, false,
                    new Runnable() { @Override public void run() { propose(RunEvent.leaveRoom(1, localPlayer)); } });
        } else if (phase == CoopRunState.Phase.RUN_VICTORY) {
            text(batch, "ACT " + runState.act() + " CO-OP RUN VICTORY!! All " + runState.floor() + " Floors Cleared & Synchronized!",
                    w * 0.06f, cy, new Color(0.4f, 1.0f, 0.55f, 1));
        } else if (phase == CoopRunState.Phase.RUN_DEFEAT) {
            text(batch, "CO-OP RUN DEFEAT", w * 0.06f, cy, Color.SALMON);
        }
        if (phase != CoopRunState.Phase.LOBBY) {
            addButton(0.06f, 0.13f, 0.20f, 0.065f, "[D] Deck & Relics", true, false,
                    new Runnable() { @Override public void run() { deckOverlayMode = "VIEW"; deckOverlayPage = 0; } });
        }
        if (interactiveMainMenu) {
            if (phase == CoopRunState.Phase.MAP_SELECT) {
                addButton(0.72f, 0.13f, 0.22f, 0.075f, "[F6] Save & Exit", true, false,
                        new Runnable() { @Override public void run() { saveInteractiveRunAndExit(); } });
            } else if (phase == CoopRunState.Phase.LOBBY || phase == CoopRunState.Phase.RUN_VICTORY
                    || phase == CoopRunState.Phase.RUN_DEFEAT) {
                addButton(0.72f, 0.13f, 0.22f, 0.075f, "[ESC] Main Menu", true, false,
                        new Runnable() { @Override public void run() { exitInteractive(); } });
            }
        }
        renderButtons(batch, w, h);
    }

    private void renderMiniActMap(SpriteBatch batch, float w, float h) {
        batch.setColor(new Color(0.04f, 0.06f, 0.11f, 0.92f));
        batch.draw(pixel, w * 0.59f, h * 0.195f, w * 0.36f, h * 0.475f);
        batch.setColor(Color.WHITE);
        text(batch, "ACT " + runState.act() + " MAP (E*=Burning Elite)", w * 0.605f, h * 0.66f, Color.GOLD);
        Map<Integer, List<CoopRunState.MapNode>> byFloor = new java.util.TreeMap<Integer, List<CoopRunState.MapNode>>();
        for (CoopRunState.MapNode n : runState.mapNodes().values()) {
            List<CoopRunState.MapNode> row = byFloor.get(n.floor);
            if (row == null) { row = new ArrayList<CoopRunState.MapNode>(); byFloor.put(n.floor, row); }
            row.add(n);
        }
        List<Integer> floors = new ArrayList<Integer>(byFloor.keySet());
        int totalRows = Math.max(1, floors.size());
        float rowH = 0.39f / totalRows;
        boolean sevenCol = runState.mapMode() == CoopRunState.MapMode.VANILLA_15 && runState.act() < 4;
        if (sevenCol) {
            for (int c = 0; c < 7; c++) {
                text(batch, String.valueOf(c + 1), w * (0.645f + c * 0.045f), h * 0.218f, Color.DARK_GRAY);
            }
        }
        Map<String, float[]> pos = new LinkedHashMap<String, float[]>();
        for (int r = 0; r < floors.size(); r++) {
            int fl = floors.get(r);
            List<CoopRunState.MapNode> nodes = byFloor.get(fl);
            float ny = 0.232f + r * rowH;
            for (int c = 0; c < nodes.size(); c++) {
                CoopRunState.MapNode n = nodes.get(c);
                float nx = sevenCol ? (0.645f + n.col * 0.045f) : (0.66f + c * 0.09f);
                pos.put(n.id, new float[]{nx, ny});
            }
        }
        // Draw non-crossing connecting path lines
        for (CoopRunState.MapNode n : runState.mapNodes().values()) {
            float[] p1 = pos.get(n.id);
            if (p1 == null) { continue; }
            for (String nextId : n.nextNodes) {
                float[] p2 = pos.get(nextId);
                if (p2 == null) { continue; }
                float x1 = w * (p1[0] + 0.006f), y1 = h * (p1[1] + rowH * 0.45f);
                float x2 = w * (p2[0] + 0.006f), y2 = h * (p2[1] + rowH * 0.45f);
                float dx = x2 - x1, dy = y2 - y1;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                float deg = (float) Math.toDegrees(Math.atan2(dy, dx));
                boolean reachableEdge = n.id.equals(runState.currentNodeId()) && runState.validNextNodes().contains(nextId);
                batch.setColor(reachableEdge ? new Color(0.25f, 0.85f, 1.0f, 0.85f) : new Color(0.35f, 0.42f, 0.55f, 0.55f));
                batch.draw(pixel, x1, y1, 0, 0, len, Math.max(1.5f, 2.0f * Settings.scale), 1, 1, deg, 0, 0, 1, 1, false, false);
            }
        }
        batch.setColor(Color.WHITE);
        for (int r = 0; r < floors.size(); r++) {
            int fl = floors.get(r);
            List<CoopRunState.MapNode> nodes = byFloor.get(fl);
            float ny = 0.232f + r * rowH;
            text(batch, "F" + fl, w * 0.598f, h * (ny + rowH * 0.72f), fl == runState.floor() ? Color.GOLD : Color.GRAY);
            for (CoopRunState.MapNode n : nodes) {
                float[] p = pos.get(n.id);
                String sym = n.kind == CoopRunState.RoomKind.MONSTER ? "M"
                        : n.kind == CoopRunState.RoomKind.ELITE ? (n.burningElite ? "E*" : "E")
                        : n.kind == CoopRunState.RoomKind.BOSS ? "B"
                        : n.kind == CoopRunState.RoomKind.REST ? "R"
                        : n.kind == CoopRunState.RoomKind.SHOP ? "$"
                        : n.kind == CoopRunState.RoomKind.TREASURE ? "T" : "?";
                Color col = n.id.equals(runState.currentNodeId()) ? Color.LIME
                        : n.burningElite ? Color.SALMON
                        : runState.validNextNodes().contains(n.id) ? Color.CYAN : Color.LIGHT_GRAY;
                text(batch, sym, w * p[0], h * (ny + rowH * 0.72f), col);
            }
        }
    }

    private void renderDeckOverlay(SpriteBatch batch, float w, float h, CoopRunState.PlayerProfile me) {
        batch.setColor(new Color(0.03f, 0.05f, 0.10f, 0.96f));
        batch.draw(pixel, w * 0.06f, h * 0.12f, w * 0.88f, h * 0.74f);
        batch.setColor(Color.WHITE);
        String header = "SMITH".equals(deckOverlayMode) || "EVENT_UPGRADE".equals(deckOverlayMode) ? "UPGRADE: Hover to preview, click any un-upgraded card (+)"
                : "SHOP_REMOVE".equals(deckOverlayMode) || "EVENT_REMOVE".equals(deckOverlayMode) ? "REMOVE CARD: Hover to preview, click any card to remove"
                : "TOKE".equals(deckOverlayMode) ? "PEACE PIPE (TOKE): Click any card to remove from your deck"
                : "EVENT_TRANSFORM".equals(deckOverlayMode) ? "TRANSFORM: Click any card to transform into a random class card"
                : "EVENT_DUPLICATE".equals(deckOverlayMode) ? "DUPLICATE: Click any card to duplicate into your deck"
                : ("DECK & RELICS (" + me.masterDeck.size() + " cards, " + me.relics.size() + " relics)  |  Hover any item to inspect");
        text(batch, header, w * 0.08f, h * 0.83f, Color.GOLD);
        for (int r = 0; r < me.relics.size() && r < 8; r++) {
            String rid = me.relics.get(r);
            addButton(0.08f + (r % 4) * 0.165f, 0.74f - (r / 4) * 0.055f, 0.155f, 0.048f,
                    relicLabel(rid), false, false, new Runnable() { @Override public void run() { } })
                    .withTip(relicLabel(rid), relicDesc(rid));
        }

        List<CoopRunState.DeckCard> list = new ArrayList<CoopRunState.DeckCard>();
        boolean upgradeFilter = "SMITH".equals(deckOverlayMode) || "EVENT_UPGRADE".equals(deckOverlayMode);
        for (CoopRunState.DeckCard dc : me.masterDeck) {
            if (upgradeFilter && dc.upgrades > 0) { continue; }
            list.add(dc);
        }
        int perPage = 12;
        int maxPage = Math.max(0, (list.size() - 1) / perPage);
        if (deckOverlayPage > maxPage) { deckOverlayPage = maxPage; }
        int start = deckOverlayPage * perPage;
        for (int i = 0; i < perPage && (start + i) < list.size(); i++) {
            final CoopRunState.DeckCard dc = list.get(start + i);
            int col = i % 3, row = i / 3;
            String lbl = cardLabel(dc.cardId, dc.upgrades) + (dc.misc > 0 ? (" [" + dc.misc + "]") : "");
            boolean clickable = !"VIEW".equals(deckOverlayMode);
            addButton(0.08f + col * 0.21f, 0.59f - row * 0.095f, 0.20f, 0.082f, lbl, clickable, false,
                    new Runnable() {
                        @Override public void run() {
                            if ("SMITH".equals(deckOverlayMode)) {
                                propose(RunEvent.restAction(1, localPlayer, "SMITH", dc.stableId));
                                deckOverlayMode = "NONE";
                            } else if ("SHOP_REMOVE".equals(deckOverlayMode)) {
                                propose(RunEvent.shopRemove(1, localPlayer, dc.stableId));
                                deckOverlayMode = "NONE";
                            } else if ("TOKE".equals(deckOverlayMode)) {
                                propose(RunEvent.restAction(1, localPlayer, "TOKE", dc.stableId));
                                deckOverlayMode = "NONE";
                            } else if (deckOverlayMode.startsWith("EVENT_") && pendingEventOpt >= 0) {
                                propose(RunEvent.eventChoose(1, localPlayer, pendingEventOpt, dc.stableId));
                                pendingEventOpt = -1;
                                deckOverlayMode = "NONE";
                            }
                        }
                    }).withCard(dc.cardId, upgradeFilter ? (dc.upgrades + 1) : dc.upgrades);
        }
        if (maxPage > 0) {
            addButton(0.08f, 0.15f, 0.16f, 0.07f, "< Prev", deckOverlayPage > 0, false,
                    new Runnable() { @Override public void run() { if (deckOverlayPage > 0) { deckOverlayPage--; } } });
            addButton(0.26f, 0.15f, 0.16f, 0.07f, "Next >", deckOverlayPage < maxPage, false,
                    new Runnable() { @Override public void run() { deckOverlayPage++; } });
        }
        addButton(0.74f, 0.15f, 0.18f, 0.07f, "[ESC] Close", true, false,
                new Runnable() { @Override public void run() { deckOverlayMode = "NONE"; } });
        renderButtons(batch, w, h);
    }

    private ClickButton addButton(float x, float y, float w, float h, String label, boolean enabled, boolean highlighted, Runnable onClick) {
        ClickButton btn = new ClickButton(x, y, w, h, label, enabled, highlighted, onClick);
        uiButtons.add(btn);
        return btn;
    }

    private void renderButtons(SpriteBatch batch, float w, float h) {
        float mx = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
        float my = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
        ClickButton hoveredPreview = null;
        for (ClickButton b : uiButtons) {
            boolean over = mx >= b.x && mx <= b.x + b.w && my >= b.y && my <= b.y + b.h;
            if (over && (!b.previewCardId.isEmpty() || !b.tipTitle.isEmpty())) {
                hoveredPreview = b;
            }
            boolean hover = b.enabled && over;
            Color bg = !b.enabled ? (over && !b.tipTitle.isEmpty() ? new Color(0.18f, 0.24f, 0.34f, 1) : new Color(0.11f, 0.13f, 0.17f, 1))
                    : b.highlighted ? new Color(0.22f, 0.44f, 0.30f, 1)
                    : hover ? new Color(0.24f, 0.34f, 0.52f, 1)
                    : new Color(0.15f, 0.21f, 0.34f, 1);
            batch.setColor(bg);
            batch.draw(pixel, w * b.x, h * b.y, w * b.w, h * b.h);
            batch.setColor(Color.WHITE);
            text(batch, b.label, w * (b.x + 0.010f), h * (b.y + b.h * 0.72f), b.enabled ? Color.WHITE : Color.LIGHT_GRAY);
        }
        if (hoveredPreview != null) {
            if (!hoveredPreview.previewCardId.isEmpty()) {
                renderNativeCardPreview(batch, w, h, hoveredPreview.previewCardId, hoveredPreview.previewCardUpgrades);
            } else if (!hoveredPreview.tipTitle.isEmpty()) {
                renderTooltipBox(batch, w, h, hoveredPreview.tipTitle, hoveredPreview.tipBody);
            }
        }
    }

    private void renderNativeCardPreview(SpriteBatch batch, float w, float h, String cardId, int upgrades) {
        try {
            String key = cardId + "#" + upgrades;
            AbstractCard card = previewCardCache.get(key);
            if (card == null) {
                card = CardLibrary.getCopy(cardId, upgrades, 0);
                if (card == null) { return; }
                previewCardCache.put(key, card);
            }
            card.current_x = card.target_x = w * 0.84f;
            card.current_y = card.target_y = h * 0.48f;
            card.drawScale = card.targetDrawScale = 0.82f;
            card.angle = card.targetAngle = 0f;
            card.render(batch);
        } catch (Throwable ignored) { }
    }

    private void renderTooltipBox(SpriteBatch batch, float w, float h, String title, String body) {
        batch.setColor(new Color(0.03f, 0.05f, 0.09f, 0.96f));
        batch.draw(pixel, w * 0.54f, h * 0.04f, w * 0.42f, h * 0.16f);
        batch.setColor(Color.WHITE);
        text(batch, title, w * 0.555f, h * 0.185f, Color.GOLD);
        String clean = body == null ? "" : body;
        int lineLen = 38;
        float ty = h * 0.145f;
        for (int pos = 0; pos < clean.length() && ty > h * 0.05f; pos += lineLen) {
            int end = Math.min(clean.length(), pos + lineLen);
            text(batch, clean.substring(pos, end), w * 0.555f, ty, Color.WHITE);
            ty -= h * 0.032f;
        }
    }

    private static String cardLabel(String cardId, int upgrades) {
        try {
            AbstractCard c = CardLibrary.getCard(cardId);
            if (c != null && c.name != null && !c.name.isEmpty()) {
                return c.name + (upgrades > 0 ? "+" : "");
            }
        } catch (Throwable ignored) { }
        return cardId + (upgrades > 0 ? "+" : "");
    }

    private static String relicLabel(String relicId) {
        try {
            AbstractRelic r = RelicLibrary.getRelic(relicId);
            if (r != null && r.name != null && !r.name.isEmpty()) { return r.name; }
        } catch (Throwable ignored) { }
        return relicId;
    }

    private static String relicDesc(String relicId) {
        try {
            AbstractRelic r = RelicLibrary.getRelic(relicId);
            if (r != null && r.description != null) { return cleanStsText(r.description); }
        } catch (Throwable ignored) { }
        return relicId;
    }

    private static String potionLabel(String potionId) {
        try {
            AbstractPotion p = PotionHelper.getPotion(potionId);
            if (p != null && p.name != null && !p.name.isEmpty()) { return p.name; }
        } catch (Throwable ignored) { }
        return potionId;
    }

    private static String potionDesc(String potionId) {
        try {
            AbstractPotion p = PotionHelper.getPotion(potionId);
            if (p != null && p.description != null) { return cleanStsText(p.description); }
        } catch (Throwable ignored) { }
        return potionId;
    }

    private static String eventOptionCardPickerKind(String evId, int opt) {
        if (evId == null) { return ""; }
        if (("cleric".equals(evId) && opt == 1) || ("wing-statue".equals(evId) && opt == 0)
                || ("golden-wing".equals(evId) && opt == 0) || ("living-wall".equals(evId) && opt == 0)
                || ("ancient-writing".equals(evId) && opt == 0) || ("old-beggar".equals(evId) && opt == 0)
                || ("falling".equals(evId) && opt == 0) || ("bonfire-spirits".equals(evId) && opt == 0)
                || ("designer-in-spire".equals(evId) && opt == 1)) {
            return "REMOVE";
        }
        if (("living-wall".equals(evId) && opt == 2) || ("the-library".equals(evId) && opt == 2)
                || ("falling".equals(evId) && opt == 2) || ("duplicator".equals(evId) && opt == 1)
                || ("designer-in-spire".equals(evId) && opt == 0)) {
            return "UPGRADE";
        }
        if ("living-wall".equals(evId) && opt == 1) { return "TRANSFORM"; }
        if ("duplicator".equals(evId) && opt == 0) { return "DUPLICATE"; }
        return "";
    }

    private static boolean canPickForEvent(CoopRunState.PlayerProfile me, String kind) {
        if (me.masterDeck.isEmpty()) { return false; }
        if ("UPGRADE".equals(kind)) {
            for (CoopRunState.DeckCard dc : me.masterDeck) { if (dc.upgrades == 0) { return true; } }
            return false;
        }
        return true;
    }

    private static String cleanStsText(String raw) {
        if (raw == null) { return ""; }
        return raw.replaceAll("#[a-zA-Z]", "").replace(" NL ", " ").replace("NL", " ").replaceAll("\\s+", " ").trim();
    }

    private void renderCombat(SpriteBatch batch, float w, float h) {
        uiButtons.clear();
        batch.setColor(new Color(0.07f, 0.10f, 0.16f, 1));
        batch.draw(pixel, w * 0.04f, h * 0.44f, w * 0.92f, h * 0.39f);
        batch.setColor(Color.WHITE);
        List<String> eIds = combatAdapter.enemyIds();
        for (int i = 0; i < eIds.size(); i++) {
            if (eIds.get(i).equals(selectedEnemyId) && combatAdapter.enemyAlive(eIds.get(i))) {
                batch.setColor(new Color(0.95f, 0.30f, 0.25f, 0.25f));
                batch.draw(pixel, w * (0.57f + i * 0.17f), h * 0.45f, w * 0.14f, h * 0.26f);
                batch.setColor(Color.WHITE);
            }
        }
        combatAdapter.renderBattle(batch, localPlayer);
        float pStep = roster.size() > 2 ? 0.036f : 0.045f;
        for (int i = 0; i < roster.size(); i++) {
            String pid = roster.get(i);
            String tag = combatAdapter.isOwnerSuspended(pid) ? "[CHOICE:" + combatAdapter.suspendedScreenKind(pid) + "]"
                    : combatAdapter.ended(pid) ? "[ENDED]" : "[READY]";
            String stance = combatAdapter.stanceId(pid);
            String stanceTag = ("NONE".equals(stance) || "Neutral".equals(stance)) ? "" : (" <" + stance + ">");
            text(batch, pid + " " + combatAdapter.playerClassName(pid)
                    + " HP:" + combatAdapter.health(pid) + "/" + combatAdapter.maxHealth(pid)
                    + " E:" + combatAdapter.energy(pid) + " BLK:" + combatAdapter.block(pid)
                    + stanceTag + combatAdapter.orbsSummary(pid) + combatAdapter.playerPowersSummary(pid) + " " + tag,
                    w * 0.05f, h * (0.81f - i * pStep), pid.equals(localPlayer) ? new Color(0.6f, 0.95f, 0.7f, 1) : Color.WHITE);
        }
        for (int i = 0; i < eIds.size(); i++) {
            String eid = eIds.get(i);
            if (!combatAdapter.enemyAlive(eid)) { continue; }
            int blk = combatAdapter.enemyBlock(eid);
            String blkTag = blk > 0 ? (" BLK:" + blk) : "";
            text(batch, (eid.equals(selectedEnemyId) ? "* " : "  ") + eid
                    + " HP:" + combatAdapter.enemyHealth(eid) + "/" + combatAdapter.enemyMaxHealth(eid) + blkTag
                    + " -> " + combatAdapter.enemyIntentTarget(eid) + " (" + combatAdapter.enemyIntentLabel(eid) + ")"
                    + combatAdapter.enemyPowersSummary(eid),
                    w * 0.50f, h * (0.81f - i * 0.045f), eid.equals(selectedEnemyId) ? new Color(1, 0.85f, 0.45f, 1) : Color.WHITE);
        }
        // Potion bar (up to 5 slots when Potion Belt is owned, with hover tooltip!)
        float mx = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
        float my = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
        String hoveredPotId = "";
        int potSlots = Math.min(5, combatAdapter.potionSlots(localPlayer));
        float potW = potSlots > 3 ? 0.095f : 0.11f;
        float potStep = potSlots > 3 ? 0.10f : 0.12f;
        for (int slot = 0; slot < potSlots; slot++) {
            boolean usable = combatAdapter.canUsePotion(localPlayer, slot);
            String pid = combatAdapter.potionId(localPlayer, slot);
            float px = 0.42f + slot * potStep;
            boolean over = mx >= px && mx <= px + potW && my >= 0.84f && my <= 0.895f;
            if (over && !pid.isEmpty()) { hoveredPotId = pid; }
            batch.setColor(usable ? new Color(0.24f, 0.22f, 0.48f, 1) : new Color(0.12f, 0.14f, 0.18f, 1));
            batch.draw(pixel, w * px, h * 0.84f, w * potW, h * 0.055f);
            batch.setColor(Color.WHITE);
            String pLbl = pid.isEmpty() ? "Empty" : potionLabel(pid);
            text(batch, "F" + (slot + 1) + ":" + pLbl,
                    w * (px + 0.005f), h * 0.885f, usable ? Color.WHITE : Color.GRAY);
        }
        if (!hoveredPotId.isEmpty()) {
            renderTooltipBox(batch, w, h, potionLabel(hoveredPotId), potionDesc(hoveredPotId));
        }
        boolean choosing = combatAdapter.isOwnerSuspended(localPlayer);
        String status = choosing ? ("CHOICE (" + combatAdapter.suspendedScreenKind(localPlayer) + ")")
                : combatAdapter.ended(localPlayer) ? "WAITING FOR TEAMMATES"
                : "YOUR TURN (Click/1-9:Card  Click/Tab:Target  F1-F3:Potion  E:End)";
        text(batch, "Floor " + runState.floor() + " Combat #" + activeCombatId + " Round " + combatAdapter.round()
                + " | Draw:" + combatAdapter.drawCount(localPlayer) + " Discard:" + combatAdapter.discardCount(localPlayer)
                + " | " + status,
                w * 0.05f, h * 0.40f, new Color(0.55f, 0.85f, 1, 1));

        // End turn button
        boolean canEnd = combatAdapter.started() && !combatAdapter.finished() && !combatAdapter.ended(localPlayer)
                && !choosing && !localCombatBusy();
        batch.setColor(canEnd ? new Color(0.20f, 0.38f, 0.28f, 1) : new Color(0.12f, 0.15f, 0.18f, 1));
        batch.draw(pixel, w * 0.83f, h * 0.34f, w * 0.13f, h * 0.08f);
        batch.setColor(Color.WHITE);
        text(batch, "[E] End Turn", w * 0.845f, h * 0.39f, canEnd ? Color.WHITE : Color.GRAY);

        // Choice overlay when local player is suspended on HAND_SELECT / GRID / CARD_REWARD
        if (choosing) {
            renderChoiceOverlay(batch, w, h);
        }
    }

    private void renderChoiceOverlay(SpriteBatch batch, float w, float h) {
        batch.setColor(new Color(0.03f, 0.05f, 0.10f, 0.92f));
        batch.draw(pixel, w * 0.10f, h * 0.26f, w * 0.80f, h * 0.46f);
        batch.setColor(Color.WHITE);
        String kind = combatAdapter.suspendedScreenKind(localPlayer);
        final int minReq = combatAdapter.choiceRequiredMin(localPlayer);
        final int maxReq = combatAdapter.choiceMaxCount(localPlayer);
        final boolean canZero = combatAdapter.choiceCanPickZero(localPlayer);
        final boolean singleInstant = (minReq == 1 && maxReq == 1 && !canZero);
        text(batch, "CHOICE REQUIRED [" + kind + "]  (Select " + minReq + ".." + maxReq + "; picked " + pendingChoiceSelections.size() + ")",
                w * 0.12f, h * 0.69f, new Color(1.0f, 0.82f, 0.35f, 1));
        List<String> optIds = combatAdapter.choiceOptionIds(localPlayer);
        List<String> optLabels = combatAdapter.choiceOptionLabels(localPlayer);
        for (int i = 0; i < optIds.size() && i < 10; i++) {
            final String oid = optIds.get(i);
            String label = "[" + (i + 1) + "] " + (i < optLabels.size() ? optLabels.get(i) : oid);
            int col = i % 5, row = i / 5;
            addButton(0.12f + col * 0.155f, 0.54f - row * 0.12f, 0.145f, 0.095f,
                    label, true, pendingChoiceSelections.contains(oid),
                    new Runnable() { @Override public void run() { toggleOrSubmitChoiceOption(oid, singleInstant, maxReq); } });
        }
        if (!singleInstant) {
            addButton(0.12f, 0.30f, 0.22f, 0.08f, "[Enter] Confirm (" + pendingChoiceSelections.size() + ")",
                    pendingChoiceSelections.size() >= minReq, false,
                    new Runnable() { @Override public void run() { confirmPendingChoice(); } });
        }
        if (canZero) {
            addButton(0.38f, 0.30f, 0.22f, 0.08f, "[S] Skip / None", true, false,
                    new Runnable() { @Override public void run() { submitCombatChoicePayload(ResumableVanillaCombatAdapter.cardPayload("NONE")); } });
        }
        renderButtons(batch, w, h);
    }

    private void ensureGraphics() {
        if (pixel == null) {
            Pixmap map = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
            map.setColor(Color.WHITE);
            map.fill();
            pixel = new Texture(map);
            map.dispose();
            font = FontHelper.tipBodyFont != null ? FontHelper.tipBodyFont : new BitmapFont();
        }
    }

    private void text(SpriteBatch batch, String value, float x, float y, Color color) {
        FontHelper.renderFontLeftTopAligned(batch, font, value, x, y, color);
    }

    private void capture(SpriteBatch batch, String name) throws Exception {
        batch.end();
        Pixmap image = null;
        try {
            int width = Gdx.graphics.getWidth(), height = Gdx.graphics.getHeight();
            image = new Pixmap(width, height, Pixmap.Format.RGBA8888);
            image.getPixels().put(ScreenUtils.getFrameBufferPixels(0, 0, width, height, true));
            image.getPixels().position(0);
            PixmapIO.writePNG(Gdx.files.absolute(root.resolve(name).toString()), image);
        } finally {
            if (image != null) { image.dispose(); }
            batch.begin();
        }
    }

    private void finish() {
        if (done || root == null) { return; }
        done = true;
        active = false;
        boolean passed = failure == null && runState != null
                && (runState.phase() == CoopRunState.Phase.RUN_VICTORY
                    || (((stopAfterAct > 0 && runState.act() > stopAfterAct)
                        || (stopAfterFloor > 0 && runState.floor() >= stopAfterFloor))
                        && runState.phase() == CoopRunState.Phase.MAP_SELECT));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("runId", System.getProperty("spirecoop.runId"));
        result.put("artifactSha256", System.getProperty("spirecoop.artifactHash"));
        result.put("runtimeSha256", System.getProperty("spirecoop.runtimeHash"));
        result.put("scope", "coop-multi-floor-run-" + mode);
        result.put("status", passed ? "passed" : "failed");
        result.put("gameFrames", frames);
        result.put("networkedRun", !"replay".equals(mode));
        result.put("networkPlayer", localPlayer);
        result.put("networkSession", sessionId);
        result.put("finalPhase", runState == null ? "NONE" : runState.phase().name());
        result.put("finalAct", runState == null ? 0 : runState.act());
        result.put("finalFloor", runState == null ? 0 : runState.floor());
        result.put("combatsCompleted", runState == null ? 0 : runState.combatCounter());
        if (runState != null) {
            Map<String, Object> playerSummaries = new LinkedHashMap<String, Object>();
            for (String pid : roster) {
                CoopRunState.PlayerProfile prof = runState.player(pid);
                if (prof == null) { continue; }
                Map<String, Object> pm = new LinkedHashMap<String, Object>();
                pm.put("class", prof.characterClass);
                pm.put("hp", prof.currentHp);
                pm.put("maxHp", prof.maxHp);
                pm.put("gold", prof.gold);
                pm.put("deckSize", prof.masterDeck.size());
                pm.put("energyMaster", prof.energyMaster);
                pm.put("relics", prof.relics);
                playerSummaries.put(pid, pm);
            }
            result.put("players", playerSummaries);
            if (runState.player("A") != null && runState.player("B") != null) {
                result.put("playerADeckSize", runState.player("A").masterDeck.size());
                result.put("playerAEnergyMaster", runState.player("A").energyMaster);
                result.put("playerARelics", runState.player("A").relics);
                result.put("playerBDeckSize", runState.player("B").masterDeck.size());
                result.put("playerBEnergyMaster", runState.player("B").energyMaster);
                result.put("playerBRelics", runState.player("B").relics);
            }
        }
        result.put("committedBoundaries", committedHashes.size());
        result.put("completedHashes", committedHashes);
        result.put("checks", checks);
        if (failure != null) { result.put("failure", failure.toString()); }
        if (peer != null) { peer.close(); }
        if (pixel != null) { pixel.dispose(); }
        Settings.FAST_MODE = oldFast;
        try {
            Path temporary = root.resolve("result-" + System.getProperty("spirecoop.runId") + ".tmp");
            Files.write(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary, root.resolve("result-" + System.getProperty("spirecoop.runId") + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception error) {
            error.printStackTrace();
        }
    }
}
