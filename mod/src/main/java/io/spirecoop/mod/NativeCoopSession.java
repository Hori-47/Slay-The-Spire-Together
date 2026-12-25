package io.spirecoop.mod;

import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.map.MapEdge;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.rooms.MonsterRoomBoss;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.CombatStateSynchronizer;
import io.spirecoop.core.PlayerRngSet;
import io.spirecoop.core.PlayerSyncSnapshot;
import io.spirecoop.core.RunRngSet;
import io.spirecoop.transport.RunPeer;
import io.spirecoop.transport.RunWire;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * STS2-aligned native co-op session controller driving real STS1 {@link AbstractDungeon}
 * screens via SpirePatches (native map, rewards, shop, campfire, treasure, events)
 * with two-tier RNG ({@link RunRngSet} + {@link PlayerRngSet}) and {@link CombatStateSynchronizer}.
 */
final class NativeCoopSession {
    static final class VoteCoord {
        final int act;
        final int floor;
        final int x;
        final int y;
        final boolean isBoss;

        VoteCoord(int act, int floor, int x, int y, boolean isBoss) {
            this.act = act;
            this.floor = floor;
            this.x = x;
            this.y = y;
            this.isBoss = isBoss;
        }
    }

    private static NativeCoopSession current;
    private static Runnable stopHook;

    private final String sessionId;
    private final String localPlayerId;
    private final boolean isHost;
    private final List<String> roster;
    private final long runSeed;
    private final int ascensionLevel;
    private final RunPeer peer;

    private RunRngSet runRng;
    private PlayerRngSet localPlayerRng;
    private final CombatStateSynchronizer synchronizer;
    private final NativeCombatBridge combatBridge;
    private final Map<String, VoteCoord> mapVotes = new LinkedHashMap<String, VoteCoord>();
    private final Map<String, Boolean> roomReady = new LinkedHashMap<String, Boolean>();
    private final Map<String, PlayerSyncSnapshot> partySnapshots = new LinkedHashMap<String, PlayerSyncSnapshot>();
    private final List<String> committedMapLog = new ArrayList<String>();

    private boolean readyFromRelay;
    private boolean finishedFromRelay;
    private boolean applyingMapCommit;
    private boolean releasingProceed;
    private boolean localProceedReady;
    private long roomReadySeq = 1L;
    private boolean dungeonLaunched;
    private boolean lastBroadcastRubyKey;
    private String lastStatus = "Connecting...";

    private NativeCoopSession(String sessionId, String localPlayerId, List<String> roster,
                              long runSeed, int ascensionLevel, RunPeer peer) {
        this.sessionId = sessionId;
        this.localPlayerId = localPlayerId;
        this.roster = Collections.unmodifiableList(new ArrayList<String>(roster));
        this.isHost = roster.get(0).equals(localPlayerId);
        this.runSeed = runSeed;
        this.ascensionLevel = ascensionLevel;
        this.peer = peer;
        this.runRng = RunRngSet.initial(runSeed);
        this.localPlayerRng = PlayerRngSet.initial(runSeed, localPlayerId);
        this.synchronizer = new CombatStateSynchronizer(sessionId, this.roster, localPlayerId, isHost);
        this.combatBridge = new NativeCombatBridge(this);
    }

    static synchronized NativeCoopSession start(String sessionId, String localPlayerId, List<String> roster,
                                                long runSeed, int ascensionLevel,
                                                String host, int port, String token, String runtimeHash) {
        stop();
        RunPeer peer = new RunPeer(host, port, sessionId, localPlayerId, token, runtimeHash);
        current = new NativeCoopSession(sessionId, localPlayerId, roster, runSeed, ascensionLevel, peer);
        return current;
    }

    static synchronized void setStopHook(Runnable hook) {
        stopHook = hook;
    }

    static synchronized void stop() {
        if (current != null) {
            try { current.peer.close(); } catch (Throwable ignored) { }
            current = null;
        }
        Runnable hook = stopHook;
        stopHook = null;
        if (hook != null) {
            try { hook.run(); } catch (Throwable ignored) { }
        }
    }

    static NativeCoopSession get() { return current; }
    static boolean isActive() { return current != null; }
    static boolean isApplyingMapCommit() { return current != null && current.applyingMapCommit; }
    boolean isReleasingProceed() { return releasingProceed; }
    boolean isLocalProceedReady() { return localProceedReady; }
    Map<String, PlayerSyncSnapshot> partySnapshots() { return Collections.unmodifiableMap(partySnapshots); }
    boolean isPlayerRoomReady(String pid) {
        Boolean v = roomReady.get(pid);
        return v != null && v.booleanValue();
    }

    String sessionId() { return sessionId; }
    String localPlayerId() { return localPlayerId; }
    boolean isHost() { return isHost; }
    List<String> roster() { return roster; }
    long runSeed() { return runSeed; }
    int ascensionLevel() { return ascensionLevel; }
    RunRngSet runRng() { return runRng; }
    void updateRunRng(RunRngSet updated) { if (updated != null) { this.runRng = updated.copy(); } }
    PlayerRngSet localPlayerRng() { return localPlayerRng; }
    CombatStateSynchronizer synchronizer() { return synchronizer; }
    NativeCombatBridge combatBridge() { return combatBridge; }
    void sendWire(RunWire msg) { peer.send(msg); }
    void onNativeCombatRoomEntered(com.megacrit.cardcrawl.rooms.AbstractRoom room, boolean burningElite) {
        if (!combatBridge.isActive()) {
            combatBridge.onEnterNativeCombatRoom(room, burningElite);
        }
    }
    boolean isRelayReady() { return readyFromRelay; }
    boolean isRelayFinished() { return finishedFromRelay; }
    boolean isDungeonLaunched() { return dungeonLaunched; }
    List<String> committedMapLog() { return Collections.unmodifiableList(committedMapLog); }
    String lastStatus() { return lastStatus; }

    void sendFinalReady() {
        peer.send(RunWire.ready(sessionId, localPlayerId));
    }

    /**
     * Starts a genuine vanilla STS1 Act 1 run (Exordium + NeowRoom + 7-column 15-floor map)
     * using the shared runSeed for map/monster RNG and independent per-player PlayerRngSet.
     */
    void launchNativeDungeon(AbstractPlayer.PlayerClass chosenClass) {
        if (dungeonLaunched) { return; }
        dungeonLaunched = true;
        Settings.seed = Long.valueOf(runSeed);
        Settings.seedSet = true;
        Settings.isDailyRun = false;
        Settings.isTrial = false;
        Settings.specialSeed = null;
        Settings.isFinalActAvailable = true;
        Settings.hasRubyKey = false;
        Settings.hasSapphireKey = false;
        Settings.hasEmeraldKey = false;
        AbstractDungeon.isAscensionMode = ascensionLevel > 0;
        AbstractDungeon.ascensionLevel = ascensionLevel;
        CardCrawlGame.chosenCharacter = chosenClass;
        AbstractDungeon.generateSeeds();
        if (CardCrawlGame.mainMenuScreen != null) {
            CardCrawlGame.mainMenuScreen.isFadingOut = true;
            CardCrawlGame.mainMenuScreen.fadeOutMusic();
        }
        lastStatus = "Entering Spire (Seed " + runSeed + ", A" + ascensionLevel + ")";
    }

    /**
     * Invoked by {@link NativeMapSyncPatch} right after {@code AbstractDungeon.generateSeeds()}:
     * binds shared {@link RunRngSet} streams (map/monster/combat) AND independent local
     * {@link PlayerRngSet} streams (rewards/shop/relic/treasure/event/transforms).
     */
    static void onAfterGenerateSeeds() {
        NativeCoopSession s = current;
        if (s == null) { return; }
        Settings.isFinalActAvailable = true;
        VanillaRngBridge.applyRunRngToDungeon(s.runRng);
        VanillaRngBridge.applyPlayerRngToDungeon(s.localPlayerRng);
    }

    void applyLocalPlayerRng() {
        VanillaRngBridge.applyPlayerRngToDungeon(localPlayerRng);
    }

    void captureLocalPlayerRng() {
        localPlayerRng = VanillaRngBridge.capturePlayerRngFromDungeon(localPlayerRng);
    }

    void broadcastLocalHudStatus() {
        if (AbstractDungeon.player == null) { return; }
        captureLocalPlayerRng();
        PlayerSyncSnapshot snap = VanillaRngBridge.captureLocalPlayer(localPlayerId, AbstractDungeon.player, localPlayerRng);
        partySnapshots.put(localPlayerId, snap);
        peer.send(RunWire.syncPlayerData(sessionId, localPlayerId, 0L, snap.toBytes()));
    }

    void setLocalProceedReady(boolean ready) {
        localProceedReady = ready;
        roomReady.put(localPlayerId, Boolean.valueOf(ready));
        broadcastLocalHudStatus();
        submitRoomReady(ready);
        lastStatus = ready
                ? ("Room ready (" + roomReadyCount() + "/" + roster.size() + ")")
                : "Cancelled room ready";
    }

    void toggleLocalProceedReady() {
        setLocalProceedReady(!localProceedReady);
    }

    /** Called by NativeRoomLifecyclePatch once allPlayersRoomReady() becomes true to execute vanilla ProceedButton. */
    void beginProceedRelease() {
        releasingProceed = true;
        localProceedReady = false;
        roomReady.clear();
        roomReadySeq++;
    }

    void endProceedRelease() {
        releasingProceed = false;
    }

    void submitMapVote(int x, int y, boolean isBoss) {
        int act = Math.max(1, AbstractDungeon.actNum);
        int floor = AbstractDungeon.floorNum;
        peer.send(RunWire.nativeMapVote(sessionId, localPlayerId, act, floor, x, y, isBoss));
        lastStatus = isBoss ? "Voted for Act " + act + " Boss" : ("Voted for map node (" + x + "," + y + ")");
    }

    void submitRoomReady(boolean ready) {
        peer.send(RunWire.nativeRoomReady(sessionId, localPlayerId, roomReadySeq, ready));
    }

    boolean allPlayersRoomReady() {
        for (String pid : roster) {
            Boolean v = roomReady.get(pid);
            if (v == null || !v.booleanValue()) { return false; }
        }
        return true;
    }

    int roomReadyCount() {
        int n = 0;
        for (String pid : roster) {
            Boolean v = roomReady.get(pid);
            if (v != null && v.booleanValue()) { n++; }
        }
        return n;
    }

    String voteLabelForNode(int x, int y) {
        StringBuilder sb = new StringBuilder();
        for (String pid : roster) {
            VoteCoord v = mapVotes.get(pid);
            if (v != null && !v.isBoss && v.x == x && v.y == y) {
                if (sb.length() > 0) { sb.append(','); }
                sb.append(pid);
            }
        }
        return sb.length() == 0 ? "" : ("[" + sb + "]");
    }

    String voteLabelForBoss() {
        StringBuilder sb = new StringBuilder();
        for (String pid : roster) {
            VoteCoord v = mapVotes.get(pid);
            if (v != null && v.isBoss) {
                if (sb.length() > 0) { sb.append(','); }
                sb.append(pid);
            }
        }
        return sb.length() == 0 ? "" : ("[" + sb + "]");
    }

    boolean allPlayersHaveAllKeys() {
        if (partySnapshots.size() < roster.size()) {
            return false;
        }
        return PlayerSyncSnapshot.allPlayersHaveAllKeys(partySnapshots.values());
    }

    /** Polled on the game thread every frame via SpireCoopMod.receivePostUpdate(). */
    void tick() {
        // Instantly broadcast Ruby Key acquisition (e.g. Campfire Recall) so teammates see act4 status live
        if (dungeonLaunched && !combatBridge.isActive() && Settings.hasRubyKey != lastBroadcastRubyKey
                && AbstractDungeon.player != null) {
            lastBroadcastRubyKey = Settings.hasRubyKey;
            broadcastLocalHudStatus();
        }
        RunWire msg;
        while ((msg = peer.poll()) != null) {
            switch (msg.kind) {
                case RunWire.READY:
                    if ("done".equals(msg.playerId)) {
                        finishedFromRelay = true;
                        lastStatus = "Co-op session closed cleanly";
                        return;
                    }
                    readyFromRelay = true;
                    lastStatus = "Connected as " + localPlayerId + " (" + roster.size() + " players)";
                    break;
                case RunWire.NATIVE_MAP_VOTE:
                    mapVotes.put(msg.playerId, new VoteCoord(msg.mapAct(), msg.mapFloor(), msg.mapX(), msg.mapY(), msg.flag));
                    lastStatus = "Map votes: " + mapVotes.size() + "/" + roster.size();
                    break;
                case RunWire.NATIVE_MAP_COMMIT:
                    mapVotes.clear();
                    roomReady.clear();
                    localProceedReady = false;
                    roomReadySeq++;
                    applyMapCommit(msg.mapAct(), msg.mapFloor(), msg.mapX(), msg.mapY(), msg.flag);
                    break;
                case RunWire.NATIVE_ROOM_READY:
                    if (msg.sequence == roomReadySeq) {
                        roomReady.put(msg.playerId, Boolean.valueOf(msg.flag));
                        lastStatus = "Room ready: " + roomReadyCount() + "/" + roster.size();
                    }
                    break;
                case RunWire.SYNC_PLAYER_DATA:
                    try {
                        PlayerSyncSnapshot snap = PlayerSyncSnapshot.fromBytes(msg.rawBytes);
                        partySnapshots.put(snap.playerId(), snap);
                        if (msg.sequence >= 1) {
                            CombatStateSynchronizer.SyncEmission em = synchronizer.onSyncPlayerDataReceived(msg.sequence, snap);
                            if (em.hostRngToBroadcast != null) {
                                peer.send(RunWire.syncRng(sessionId, localPlayerId, em.epoch, em.hostRngToBroadcast.toBytes()));
                            }
                            combatBridge.onSyncStateUpdated();
                        }
                    } catch (IOException err) {
                        throw new IllegalStateException("Failed to decode SYNC_PLAYER_DATA", err);
                    }
                    break;
                case RunWire.SYNC_RNG:
                    try {
                        RunRngSet synced = RunRngSet.fromBytes(msg.rawBytes);
                        runRng = synced;
                        synchronizer.onSyncRngReceived(msg.sequence, synced);
                        combatBridge.onSyncStateUpdated();
                    } catch (IOException err) {
                        throw new IllegalStateException("Failed to decode SYNC_RNG", err);
                    }
                    break;
                case RunWire.COMBAT_EVENT:
                    combatBridge.onCombatEvent(msg.combatEvent);
                    break;
                case RunWire.COMBAT_COMMITTED:
                    combatBridge.onCombatCommitted(msg.combatId, msg.sequence, msg.hash);
                    break;
                default:
                    break;
            }
        }
    }

    private void applyMapCommit(int act, int floor, int x, int y, boolean isBoss) {
        if (AbstractDungeon.map == null) {
            throw new IllegalStateException("Cannot apply NATIVE_MAP_COMMIT before AbstractDungeon.map exists");
        }
        applyingMapCommit = true;
        try {
            if (isBoss) {
                MapRoomNode curr = AbstractDungeon.getCurrMapNode();
                if (curr != null) {
                    curr.taken = true;
                    for (MapEdge edge : curr.getEdges()) { edge.markAsTaken(); }
                }
                MapRoomNode bossNode = new MapRoomNode(-1, 15);
                bossNode.room = new MonsterRoomBoss();
                AbstractDungeon.nextRoom = bossNode;
                if (AbstractDungeon.pathY.size() > 1) {
                    AbstractDungeon.pathX.add(AbstractDungeon.pathX.get(AbstractDungeon.pathX.size() - 1));
                    AbstractDungeon.pathY.add(AbstractDungeon.pathY.get(AbstractDungeon.pathY.size() - 1) + 1);
                } else {
                    AbstractDungeon.pathX.add(1);
                    AbstractDungeon.pathY.add(15);
                }
                AbstractDungeon.nextRoomTransitionStart();
                committedMapLog.add("A" + act + ":F" + floor + ":BOSS");
                lastStatus = "Entering Act " + act + " Boss!";
                return;
            }
            if (y < 0 || y >= AbstractDungeon.map.size() || x < 0 || x >= AbstractDungeon.map.get(y).size()) {
                throw new IllegalStateException("Map commit out of bounds: (" + x + "," + y + ")");
            }
            MapRoomNode target = AbstractDungeon.map.get(y).get(x);
            if (target == null || target.room == null) {
                throw new IllegalStateException("Map commit target has no room: (" + x + "," + y + ")");
            }
            MapRoomNode curr = AbstractDungeon.getCurrMapNode();
            if (y == 0) {
                AbstractDungeon.firstRoomChosen = true;
            } else if (curr != null) {
                curr.taken = true;
                MapEdge edge = curr.getEdgeConnectedTo(target);
                if (edge != null) { edge.markAsTaken(); }
            }
            AbstractDungeon.nextRoom = target;
            AbstractDungeon.pathX.add(Integer.valueOf(x));
            AbstractDungeon.pathY.add(Integer.valueOf(y));
            CardCrawlGame.metricData.path_taken.add(target.getRoom().getMapSymbol());
            AbstractDungeon.dungeonMapScreen.clicked = true;
            AbstractDungeon.nextRoomTransitionStart();
            committedMapLog.add("A" + act + ":F" + floor + ":(" + x + "," + y + "):" + target.getRoom().getMapSymbol());
            lastStatus = "Traveling to (" + x + "," + y + ") " + target.getRoom().getMapSymbol();
        } finally {
            applyingMapCommit = false;
        }
    }

    /**
     * Computes a deterministic SHA-256 over the entire live vanilla STS1 Act map
     * (all nodes, room symbols, Burning Elite flag, directed edges, and Boss key).
     */
    static String canonicalNativeMapHash() {
        if (AbstractDungeon.map == null) { return ""; }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF("native-sts1-map/v1");
            out.writeInt(AbstractDungeon.actNum);
            out.writeUTF(AbstractDungeon.bossKey == null ? "" : AbstractDungeon.bossKey);
            out.writeInt(AbstractDungeon.map.size());
            for (int row = 0; row < AbstractDungeon.map.size(); row++) {
                ArrayList<MapRoomNode> cols = AbstractDungeon.map.get(row);
                out.writeInt(cols.size());
                for (int col = 0; col < cols.size(); col++) {
                    MapRoomNode n = cols.get(col);
                    out.writeInt(n.x);
                    out.writeInt(n.y);
                    boolean hasRoom = n.room != null;
                    out.writeBoolean(hasRoom);
                    out.writeUTF(hasRoom ? n.room.getMapSymbol() : ".");
                    out.writeBoolean(n.hasEmeraldKey);
                    ArrayList<MapEdge> edges = n.getEdges();
                    out.writeInt(edges.size());
                    for (MapEdge e : edges) {
                        out.writeInt(e.dstX);
                        out.writeInt(e.dstY);
                    }
                }
            }
            out.flush();
            return Checksums.sha256(baos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
