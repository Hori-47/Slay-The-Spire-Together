package io.spirecoop.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic pre-combat / checkpoint state & RNG synchronization barrier,
 * strictly modeled after STS2 {@code MegaCrit.Sts2.Core.Multiplayer.CombatStateSynchronizer}.
 *
 * <p>Key protocol invariants (matching STS2):
 * <ol>
 *   <li>Messages ({@code SyncPlayerData} and {@code SyncRng}) may arrive BEFORE {@link #startSync}
 *       is called on a slower peer and are buffered by {@code syncEpoch} for that sync window.</li>
 *   <li>Between {@link #startSync} and completion, {@link #isMutationLocked()} is {@code true}:
 *       no local player state or RNG state may be mutated.</li>
 *   <li>The Host snapshots its {@link RunRngSet} inside {@link #startSync}, but ONLY releases
 *       {@code SyncRng} to clients once it holds EVERY active peer's {@code SyncPlayerData}.
 *       Clients cannot complete syncing before receiving {@code SyncRng}, guaranteeing ordered
 *       delivery of all pre-combat mutations before any peer enters combat.</li>
 *   <li>If a peer disconnects mid-sync, {@link #onPeerDisconnected(String)} re-evaluates whether
 *       remaining active peers can finish syncing.</li>
 * </ol>
 */
public final class CombatStateSynchronizer {
    public enum State {
        IDLE,
        SYNCING,
        COMPLETED
    }

    /**
     * Outbound messages that the caller must transmit over the network after invoking
     * {@link #startSync}, {@link #onSyncPlayerDataReceived}, or {@link #onPeerDisconnected}.
     */
    public static final class SyncEmission {
        public final long epoch;
        public final PlayerSyncSnapshot playerDataToSend; // non-null on startSync
        public final RunRngSet hostRngToBroadcast;        // non-null only on Host when barrier releases

        public SyncEmission(long epoch, PlayerSyncSnapshot playerDataToSend, RunRngSet hostRngToBroadcast) {
            this.epoch = epoch;
            this.playerDataToSend = playerDataToSend;
            this.hostRngToBroadcast = hostRngToBroadcast;
        }
    }

    /**
     * Immutable, canonically ordered result produced identically on every peer once a sync window completes.
     */
    public static final class SyncedCombatSetup {
        public final long epoch;
        public final List<PlayerSyncSnapshot> players; // ordered by roster
        public final RunRngSet runRng;
        public final String syncHash;

        public SyncedCombatSetup(long epoch, List<PlayerSyncSnapshot> players, RunRngSet runRng) {
            this.epoch = epoch;
            this.players = Collections.unmodifiableList(new ArrayList<PlayerSyncSnapshot>(players));
            this.runRng = runRng.copy();
            this.syncHash = Checksums.sha256(canonicalBytes());
        }

        public byte[] canonicalBytes() {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                DataOutputStream out = new DataOutputStream(baos);
                out.writeUTF("synced-combat-setup/v1");
                out.writeLong(epoch);
                runRng.writeTo(out);
                out.writeInt(players.size());
                for (PlayerSyncSnapshot p : players) {
                    p.writeTo(out);
                }
                out.flush();
                return baos.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        public boolean allPlayersHaveAllKeys() {
            return PlayerSyncSnapshot.allPlayersHaveAllKeys(players);
        }
    }

    private final String sessionId;
    private final List<String> roster;
    private final String localPlayerId;
    private final boolean isHost;

    private final Set<String> disconnectedPeers = new HashSet<String>();
    private final Map<Long, Map<String, PlayerSyncSnapshot>> bufferedPlayerData = new HashMap<Long, Map<String, PlayerSyncSnapshot>>();
    private final Map<Long, RunRngSet> bufferedRng = new HashMap<Long, RunRngSet>();

    private State state = State.IDLE;
    private long currentEpoch = 0;
    private long nextEpoch = 1;
    private RunRngSet pendingHostRngSnapshot = null;
    private boolean hostRngBroadcastedForEpoch = false;
    private SyncedCombatSetup completedSetup = null;

    public CombatStateSynchronizer(String sessionId, List<String> roster, String localPlayerId, boolean isHost) {
        if (sessionId == null || sessionId.isEmpty()) {
            throw new IllegalArgumentException("Missing sessionId");
        }
        if (roster == null || roster.size() < 2 || roster.size() > 4) {
            throw new IllegalArgumentException("Invalid roster size");
        }
        if (!roster.contains(localPlayerId)) {
            throw new IllegalArgumentException("localPlayerId not in roster: " + localPlayerId);
        }
        this.sessionId = sessionId;
        this.roster = Collections.unmodifiableList(new ArrayList<String>(roster));
        this.localPlayerId = localPlayerId;
        this.isHost = isHost;
    }

    public String sessionId() { return sessionId; }
    public List<String> roster() { return roster; }
    public String localPlayerId() { return localPlayerId; }
    public boolean isHost() { return isHost; }
    public State state() { return state; }
    public long currentEpoch() { return currentEpoch; }
    public boolean isMutationLocked() { return state == State.SYNCING; }
    public boolean isSyncComplete() { return state == State.COMPLETED; }

    /**
     * Begins a sync window before entering a combat room (or save checkpoint).
     * Must be called exactly once per sync window while in {@link State#IDLE}.
     *
     * @param localSnapshot local player's full out-of-combat snapshot
     * @param hostRngSnapshot required on Host (snapshotted immediately); ignored/null on Clients
     * @return outbound message(s) to send over the network
     */
    public SyncEmission startSync(PlayerSyncSnapshot localSnapshot, RunRngSet hostRngSnapshot) {
        if (state != State.IDLE) {
            throw new IllegalStateException("startSync called while state=" + state);
        }
        if (localSnapshot == null || !localPlayerId.equals(localSnapshot.playerId())) {
            throw new IllegalArgumentException("localSnapshot must belong to local player " + localPlayerId);
        }
        if (isHost && hostRngSnapshot == null) {
            throw new IllegalArgumentException("Host must provide RunRngSet snapshot at startSync");
        }
        currentEpoch = nextEpoch++;
        state = State.SYNCING;
        completedSetup = null;
        hostRngBroadcastedForEpoch = false;
        pendingHostRngSnapshot = isHost ? hostRngSnapshot.copy() : null;

        putPlayerData(currentEpoch, localSnapshot);
        RunRngSet rngToBroadcast = checkSyncCompleted();
        return new SyncEmission(currentEpoch, localSnapshot, rngToBroadcast);
    }

    /**
     * Records a {@code SyncPlayerData} received from another peer.
     * Safe to call even BEFORE {@link #startSync} has been called for {@code epoch}.
     */
    public SyncEmission onSyncPlayerDataReceived(long epoch, PlayerSyncSnapshot snapshot) {
        if (epoch < 1) {
            throw new IllegalArgumentException("Invalid sync epoch: " + epoch);
        }
        if (snapshot == null || !roster.contains(snapshot.playerId())) {
            throw new IllegalArgumentException("Unknown player in SyncPlayerData: " + snapshot);
        }
        if (epoch < currentEpoch) {
            throw new IllegalStateException("Stale SyncPlayerData epoch " + epoch + " < current " + currentEpoch);
        }
        putPlayerData(epoch, snapshot);
        RunRngSet rngToBroadcast = (state == State.SYNCING && epoch == currentEpoch) ? checkSyncCompleted() : null;
        return new SyncEmission(epoch, null, rngToBroadcast);
    }

    /**
     * Records a {@code SyncRng} received from the Host.
     * Safe to call even BEFORE {@link #startSync} has been called for {@code epoch}.
     */
    public void onSyncRngReceived(long epoch, RunRngSet rng) {
        if (epoch < 1 || rng == null) {
            throw new IllegalArgumentException("Invalid SyncRng for epoch " + epoch);
        }
        if (epoch < currentEpoch) {
            throw new IllegalStateException("Stale SyncRng epoch " + epoch + " < current " + currentEpoch);
        }
        RunRngSet existing = bufferedRng.put(Long.valueOf(epoch), rng.copy());
        if (existing != null && !existing.equals(rng)) {
            throw new IllegalStateException("Conflicting SyncRng received for epoch " + epoch);
        }
        if (state == State.SYNCING && epoch == currentEpoch) {
            checkSyncCompleted();
        }
    }

    /**
     * Handles a peer disconnect; may unblock an active sync barrier.
     */
    public SyncEmission onPeerDisconnected(String peerId) {
        if (!roster.contains(peerId) || localPlayerId.equals(peerId)) {
            return new SyncEmission(currentEpoch, null, null);
        }
        disconnectedPeers.add(peerId);
        RunRngSet rngToBroadcast = (state == State.SYNCING) ? checkSyncCompleted() : null;
        return new SyncEmission(currentEpoch, null, rngToBroadcast);
    }

    public void onPeerReconnected(String peerId) {
        disconnectedPeers.remove(peerId);
    }

    /**
     * Returns the completed canonical combat setup and resets to {@link State#IDLE} for the next sync window.
     */
    public SyncedCombatSetup consumeCompletedSync() {
        if (state != State.COMPLETED || completedSetup == null) {
            throw new IllegalStateException("Sync is not complete (state=" + state + ")");
        }
        SyncedCombatSetup result = completedSetup;
        bufferedPlayerData.remove(Long.valueOf(currentEpoch));
        bufferedRng.remove(Long.valueOf(currentEpoch));
        pendingHostRngSnapshot = null;
        completedSetup = null;
        state = State.IDLE;
        return result;
    }

    /**
     * Guard helper callers can invoke before any local player/RNG mutation.
     */
    public void assertCanMutateState() {
        if (isMutationLocked()) {
            throw new IllegalStateException("Cannot mutate player or RNG state during CombatStateSynchronizer window (epoch=" + currentEpoch + ")");
        }
    }

    private void putPlayerData(long epoch, PlayerSyncSnapshot snapshot) {
        Long key = Long.valueOf(epoch);
        Map<String, PlayerSyncSnapshot> byPlayer = bufferedPlayerData.get(key);
        if (byPlayer == null) {
            byPlayer = new LinkedHashMap<String, PlayerSyncSnapshot>();
            bufferedPlayerData.put(key, byPlayer);
        }
        PlayerSyncSnapshot prev = byPlayer.put(snapshot.playerId(), snapshot);
        if (prev != null && !prev.equals(snapshot)) {
            throw new IllegalStateException("Conflicting SyncPlayerData for " + snapshot.playerId() + " at epoch " + epoch);
        }
    }

    private RunRngSet checkSyncCompleted() {
        if (state != State.SYNCING) {
            return null;
        }
        Long key = Long.valueOf(currentEpoch);
        Map<String, PlayerSyncSnapshot> byPlayer = bufferedPlayerData.get(key);
        if (byPlayer == null) {
            return null;
        }
        for (String pid : roster) {
            if (!disconnectedPeers.contains(pid) && !byPlayer.containsKey(pid)) {
                return null;
            }
        }
        // All active peers' SyncPlayerData are now present!
        RunRngSet rngToBroadcast = null;
        if (isHost && !hostRngBroadcastedForEpoch) {
            hostRngBroadcastedForEpoch = true;
            rngToBroadcast = pendingHostRngSnapshot.copy();
            bufferedRng.put(key, rngToBroadcast.copy());
        }
        RunRngSet syncedRng = bufferedRng.get(key);
        if (syncedRng == null) {
            // Clients MUST wait for Host SyncRng before completing sync!
            return null;
        }
        List<PlayerSyncSnapshot> ordered = new ArrayList<PlayerSyncSnapshot>();
        for (String pid : roster) {
            PlayerSyncSnapshot snap = byPlayer.get(pid);
            if (snap != null) {
                ordered.add(snap);
            }
        }
        completedSetup = new SyncedCombatSetup(currentEpoch, ordered, syncedRng);
        state = State.COMPLETED;
        return rngToBroadcast;
    }
}
