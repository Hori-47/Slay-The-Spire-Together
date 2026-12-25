package io.spirecoop.transport;

import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerSyncSnapshot;
import io.spirecoop.core.RunRngSet;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * STS2-aligned Host coordinator for native STS1 screen co-op runs.
 *
 * <p>Unlike the legacy {@link RunRelay}, {@code NativeRunRelay} does NOT simulate simplified
 * outer-run rules in {@code CoopRunState}. Instead it coordinates:
 * <ul>
 *   <li>Native map voting ({@code NATIVE_MAP_VOTE} -&gt; {@code NATIVE_MAP_COMMIT})</li>
 *   <li>Per-room Proceed readiness ({@code NATIVE_ROOM_READY})</li>
 *   <li>STS2-style {@code CombatStateSynchronizer} pre-combat/checkpoint barriers
 *       ({@code SYNC_PLAYER_DATA} from every active peer + Host-gated {@code SYNC_RNG})</li>
 *   <li>Embedded deterministic multi-queue combat ({@link PlayerActionQueues}) with SHA-256
 *       verification at every pause/complete/end boundary and unified replay journaling</li>
 *   <li>Reconnect catchup and isolated Host co-op save snapshots</li>
 * </ul>
 */
public final class NativeRunRelay {
    private static final int MAX_COMBAT_EVENTS = 4096;

    public static void main(String[] args) throws Exception {
        if (args.length < 4 || args.length > 5) {
            throw new IllegalArgumentException("portFile session token contentHash [A,B,...]");
        }
        List<String> roster = args.length == 5 ? Arrays.asList(args[4].split(",", -1)) : Arrays.asList("A", "B");
        String bind = System.getProperty("spirecoop.bindAddress", "127.0.0.1");
        int preferredPort = Integer.parseInt(System.getProperty("spirecoop.preferredPort", "0"));
        boolean allowReconnect = Boolean.parseBoolean(System.getProperty("spirecoop.allowReconnect", "false"));
        run(Paths.get(args[0]), bind, preferredPort, args[1], args[2], args[3], roster, allowReconnect);
    }

    public static void run(Path portFile, final String bindAddress, final int preferredPort,
                           final String session, final String token, final String contentHash,
                           final List<String> roster, final boolean allowReconnect) throws Exception {
        if (roster == null || roster.size() < 2 || roster.size() > 4) {
            throw new IllegalArgumentException("Invalid roster size");
        }
        final String hostId = roster.get(0);
        final BlockingQueue<Inbound> inbound = new ArrayBlockingQueue<Inbound>(1024);
        final Map<String, Socket> peers = new LinkedHashMap<String, Socket>();
        final Set<String> disconnected = new HashSet<String>();
        final List<RunWire> history = new java.util.ArrayList<RunWire>();
        final Path journalPath = portFile.resolveSibling("native-run-replay.frames");

        try (OutputStream journal = Files.newOutputStream(journalPath, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
             final ServerSocket server = new ServerSocket(preferredPort, Math.max(4, roster.size()),
                     InetAddress.getByName(bindAddress))) {
            server.setSoTimeout(90000);
            Files.write(portFile, Integer.toString(server.getLocalPort()).getBytes(StandardCharsets.UTF_8));

            while (peers.size() < roster.size()) {
                final Socket socket = server.accept();
                socket.setSoTimeout(10000);
                socket.setTcpNoDelay(true);
                RunWire hello;
                try { hello = RunWire.read(socket.getInputStream()); }
                catch (IOException err) { socket.close(); throw err; }
                final String id = hello.playerId;
                if (hello.kind != RunWire.HELLO || !session.equals(hello.sessionId)
                        || !token.equals(hello.token) || !roster.contains(id) || peers.containsKey(id)
                        || hello.handshake.getProtocolVersion() != RunWire.PROTOCOL_VERSION
                        || !RunWire.MOD_VERSION.equals(hello.handshake.getModVersion())
                        || !contentHash.equals(hello.handshake.getContentHash())) {
                    socket.close();
                    throw new IOException("NativeRunRelay handshake rejected");
                }
                socket.setSoTimeout(180000);
                peers.put(id, socket);
                startPeerReader(id, socket, inbound);
            }

            if (allowReconnect) {
                server.setSoTimeout(0);
                Thread acceptor = new Thread(new Runnable() {
                    @Override public void run() {
                        while (!server.isClosed()) {
                            try {
                                Socket socket = server.accept();
                                socket.setSoTimeout(10000);
                                socket.setTcpNoDelay(true);
                                RunWire hello = RunWire.read(socket.getInputStream());
                                String id = hello.playerId;
                                if (hello.kind != RunWire.HELLO || !session.equals(hello.sessionId)
                                        || !token.equals(hello.token) || !roster.contains(id)
                                        || hello.handshake.getProtocolVersion() != RunWire.PROTOCOL_VERSION
                                        || !RunWire.MOD_VERSION.equals(hello.handshake.getModVersion())
                                        || !contentHash.equals(hello.handshake.getContentHash())) {
                                    socket.close();
                                    continue;
                                }
                                socket.setSoTimeout(180000);
                                inbound.put(Inbound.reconnect(id, socket));
                            } catch (Throwable ignored) {
                                if (server.isClosed()) { return; }
                            }
                        }
                    }
                }, "native-run-relay-reconnect-accept");
                acceptor.setDaemon(true);
                acceptor.start();
            }

            for (Map.Entry<String, Socket> peer : peers.entrySet()) {
                RunWire.writeSocket(peer.getValue(), RunWire.ready(session, peer.getKey()));
            }

            // Native map vote state: keyed by playerId -> "act:floor:x:y:boss"
            Map<String, String> mapVotes = new LinkedHashMap<String, String>();
            Map<String, RunWire> mapVoteFrames = new HashMap<String, RunWire>();

            // CombatStateSynchronizer barrier tracking by epoch
            Map<Long, Set<String>> syncPlayerArrivals = new HashMap<Long, Set<String>>();
            Map<Long, RunWire> heldHostRng = new HashMap<Long, RunWire>();
            Set<Long> releasedEpochs = new HashSet<Long>();

            // Embedded multi-queue combat state (activated when SYNC_RNG releases for an epoch)
            PlayerActionQueues combatQueues = null;
            long activeCombatId = 0;
            long nextCombatSeq = 1;
            long runningAction = 0;
            long awaitingCombatChecksumSeq = 0;
            boolean pendingEndCombat = false;
            boolean combatEnded = false;
            ArrayDeque<Command> pendingCommands = new ArrayDeque<Command>();
            ArrayDeque<PlayerChoice> pendingChoices = new ArrayDeque<PlayerChoice>();
            Map<String, String> pauseVotes = new HashMap<String, String>();
            Map<String, String> completeVotes = new HashMap<String, String>();
            Map<String, String> combatChecksumVotes = new HashMap<String, String>();
            long votedPauseAction = 0, votedPauseChoice = 0;
            String votedPauseOwner = "";
            long votedCompleteAction = 0;
            boolean votedCompleteOver = false;

            Set<String> finishedPeers = new HashSet<String>();

            while (finishedPeers.size() < roster.size()) {
                Inbound item = inbound.poll(150, TimeUnit.SECONDS);
                if (item == null) {
                    throw new IOException("NativeRunRelay timed out waiting for peers");
                }
                if (item.reconnectSocket != null) {
                    Socket old = peers.remove(item.player);
                    if (old != null) { try { old.close(); } catch (IOException ignored) { } }
                    Socket ns = item.reconnectSocket;
                    try {
                        RunWire.writeSocket(ns, RunWire.catchupBegin(session, item.player));
                        for (RunWire hist : history) {
                            RunWire.writeSocket(ns, hist);
                        }
                        RunWire.writeSocket(ns, RunWire.catchupEnd(session, item.player));
                        RunWire.writeSocket(ns, RunWire.ready(session, item.player));
                        peers.put(item.player, ns);
                        disconnected.remove(item.player);
                        startPeerReader(item.player, ns, inbound);
                    } catch (IOException err) {
                        try { ns.close(); } catch (IOException ignored) { }
                        disconnected.add(item.player);
                    }
                    continue;
                }
                if (item.error != null) {
                    if (allowReconnect && !finishedPeers.contains(item.player)) {
                        Socket cur = peers.get(item.player);
                        if (cur == item.sourceSocket) {
                            peers.remove(item.player);
                            disconnected.add(item.player);
                            try { cur.close(); } catch (IOException ignored) { }
                        }
                        continue;
                    }
                    throw new IOException("Peer lost or timed out", item.error);
                }
                RunWire msg = item.message;

                switch (msg.kind) {
                    case RunWire.NATIVE_MAP_VOTE: {
                        if (!session.equals(msg.sessionId) || !item.player.equals(msg.playerId)) {
                            throw new IOException("Invalid NATIVE_MAP_VOTE from " + item.player);
                        }
                        broadcast(peers, journal, history, msg, false);
                        String sig = msg.mapAct() + ":" + msg.mapFloor() + ":" + msg.mapX() + ":" + msg.mapY() + ":" + msg.flag;
                        mapVotes.put(item.player, sig);
                        mapVoteFrames.put(item.player, msg);
                        if (allActivePresent(roster, disconnected, mapVotes.keySet())) {
                            RunWire chosen = resolveMapConsensus(roster, disconnected, mapVotes, mapVoteFrames, hostId);
                            mapVotes.clear();
                            mapVoteFrames.clear();
                            broadcast(peers, journal, history,
                                    RunWire.nativeMapCommit(session, chosen.mapAct(), chosen.mapFloor(),
                                            chosen.mapX(), chosen.mapY(), chosen.flag), true);
                        }
                        break;
                    }

                    case RunWire.NATIVE_ROOM_READY: {
                        if (!session.equals(msg.sessionId) || !item.player.equals(msg.playerId)) {
                            throw new IOException("Invalid NATIVE_ROOM_READY from " + item.player);
                        }
                        broadcast(peers, journal, history, msg, false);
                        break;
                    }

                    case RunWire.SYNC_PLAYER_DATA: {
                        if (!session.equals(msg.sessionId) || !item.player.equals(msg.playerId)) {
                            throw new IOException("Invalid SYNC_PLAYER_DATA from " + item.player);
                        }
                        // Validate payload structure defensively before relaying
                        PlayerSyncSnapshot parsed = PlayerSyncSnapshot.fromBytes(msg.rawBytes);
                        if (!item.player.equals(parsed.playerId())) {
                            throw new IOException("SYNC_PLAYER_DATA owner mismatch");
                        }
                        // epoch == 0 is a live out-of-combat HUD/key status update (non-barrier, not journaled)
                        if (msg.sequence == 0) {
                            broadcast(peers, journal, history, msg, false);
                            break;
                        }
                        Long epochKey = Long.valueOf(msg.sequence);
                        Set<String> arrived = syncPlayerArrivals.get(epochKey);
                        if (arrived == null) {
                            arrived = new HashSet<String>();
                            syncPlayerArrivals.put(epochKey, arrived);
                        }
                        arrived.add(item.player);
                        broadcast(peers, journal, history, msg, true);

                        // If Host RNG was already buffered and all active peers' data have now arrived, release SYNC_RNG!
                        if (!releasedEpochs.contains(epochKey) && heldHostRng.containsKey(epochKey)
                                && allActivePresent(roster, disconnected, arrived)) {
                            RunWire rngMsg = heldHostRng.remove(epochKey);
                            releasedEpochs.add(epochKey);
                            broadcast(peers, journal, history, rngMsg, true);
                            // Activate combat queues for this sync epoch
                            activeCombatId = msg.sequence;
                            combatQueues = new PlayerActionQueues(session, activeCombatId, roster, MAX_COMBAT_EVENTS);
                            nextCombatSeq = 1;
                            runningAction = 0;
                            awaitingCombatChecksumSeq = 0;
                            pendingEndCombat = false;
                            combatEnded = false;
                            pendingCommands.clear();
                            pendingChoices.clear();
                            pauseVotes.clear();
                            completeVotes.clear();
                            combatChecksumVotes.clear();
                        }
                        break;
                    }

                    case RunWire.SYNC_RNG: {
                        if (!session.equals(msg.sessionId) || !hostId.equals(item.player)) {
                            throw new IOException("Only host '" + hostId + "' may send SYNC_RNG, got " + item.player);
                        }
                        // Validate RunRngSet payload defensively
                        RunRngSet.fromBytes(msg.rawBytes);
                        Long epochKey = Long.valueOf(msg.sequence);
                        if (releasedEpochs.contains(epochKey)) {
                            throw new IOException("Duplicate SYNC_RNG for epoch " + epochKey);
                        }
                        Set<String> arrived = syncPlayerArrivals.get(epochKey);
                        if (arrived != null && allActivePresent(roster, disconnected, arrived)) {
                            releasedEpochs.add(epochKey);
                            broadcast(peers, journal, history, msg, true);
                            activeCombatId = msg.sequence;
                            combatQueues = new PlayerActionQueues(session, activeCombatId, roster, MAX_COMBAT_EVENTS);
                            nextCombatSeq = 1;
                            runningAction = 0;
                            awaitingCombatChecksumSeq = 0;
                            pendingEndCombat = false;
                            combatEnded = false;
                            pendingCommands.clear();
                            pendingChoices.clear();
                            pauseVotes.clear();
                            completeVotes.clear();
                            combatChecksumVotes.clear();
                        } else {
                            // Hold Host RNG until every active peer's SYNC_PLAYER_DATA has been relayed
                            heldHostRng.put(epochKey, msg);
                        }
                        break;
                    }

                    case RunWire.COMBAT_COMMAND: {
                        if (combatQueues == null || combatEnded || pendingEndCombat
                                || !item.player.equals(msg.command.getPlayerId())
                                || !session.equals(msg.command.getSessionId())) {
                            throw new IOException("Invalid COMBAT_COMMAND from " + item.player);
                        }
                        pendingCommands.addLast(msg.command);
                        break;
                    }

                    case RunWire.COMBAT_CHOICE: {
                        if (combatQueues == null || combatEnded || pendingEndCombat
                                || !item.player.equals(msg.choice.getPlayerId())
                                || !session.equals(msg.choice.getSessionId())) {
                            throw new IOException("Invalid COMBAT_CHOICE from " + item.player);
                        }
                        pendingChoices.addLast(msg.choice);
                        break;
                    }

                    case RunWire.COMBAT_PAUSE_REPORT: {
                        if (combatQueues == null || runningAction == 0 || awaitingCombatChecksumSeq != 0
                                || msg.combatId != activeCombatId || msg.actionId != runningAction || !completeVotes.isEmpty()) {
                            throw new IOException("Invalid COMBAT_PAUSE_REPORT from " + item.player);
                        }
                        String sig = msg.actionId + ":" + msg.choiceId + ":" + msg.choiceOwner;
                        if (pauseVotes.put(item.player, sig) != null) { throw new IOException("Duplicate PAUSE_REPORT"); }
                        votedPauseAction = msg.actionId; votedPauseChoice = msg.choiceId; votedPauseOwner = msg.choiceOwner;
                        if (pauseVotes.size() == activePeerCount(roster, disconnected)) {
                            if (new HashSet<String>(pauseVotes.values()).size() != 1) {
                                throw new IOException("COMBAT_PAUSE_REPORT disagreement");
                            }
                            PlayerActionQueues.Event pauseEv = PlayerActionQueues.Event.pause(
                                    nextCombatSeq++, activeCombatId, votedPauseAction, votedPauseChoice, votedPauseOwner);
                            combatQueues.apply(pauseEv);
                            broadcast(peers, journal, history, RunWire.combatEvent(pauseEv), true);
                            runningAction = 0;
                            awaitingCombatChecksumSeq = pauseEv.sequence;
                            pauseVotes.clear();
                        }
                        break;
                    }

                    case RunWire.COMBAT_COMPLETE_REPORT: {
                        if (combatQueues == null || runningAction == 0 || awaitingCombatChecksumSeq != 0
                                || msg.combatId != activeCombatId || msg.actionId != runningAction || !pauseVotes.isEmpty()) {
                            throw new IOException("Invalid COMBAT_COMPLETE_REPORT from " + item.player);
                        }
                        String sig = msg.actionId + ":" + msg.flag;
                        if (completeVotes.put(item.player, sig) != null) { throw new IOException("Duplicate COMPLETE_REPORT"); }
                        votedCompleteAction = msg.actionId; votedCompleteOver = msg.flag;
                        if (completeVotes.size() == activePeerCount(roster, disconnected)) {
                            if (new HashSet<String>(completeVotes.values()).size() != 1) {
                                throw new IOException("COMBAT_COMPLETE_REPORT disagreement");
                            }
                            PlayerActionQueues.Event compEv = PlayerActionQueues.Event.transition(
                                    nextCombatSeq++, activeCombatId, PlayerActionQueues.Kind.COMPLETE, votedCompleteAction);
                            combatQueues.apply(compEv);
                            broadcast(peers, journal, history, RunWire.combatEvent(compEv), true);
                            runningAction = 0;
                            awaitingCombatChecksumSeq = compEv.sequence;
                            pendingEndCombat = votedCompleteOver;
                            completeVotes.clear();
                        }
                        break;
                    }

                    case RunWire.COMBAT_CHECKSUM: {
                        if (combatQueues == null || awaitingCombatChecksumSeq == 0 || msg.combatId != activeCombatId
                                || msg.sequence != awaitingCombatChecksumSeq) {
                            throw new IOException("Unexpected COMBAT_CHECKSUM from " + item.player);
                        }
                        if (combatChecksumVotes.put(item.player, msg.hash) != null) { throw new IOException("Duplicate COMBAT_CHECKSUM"); }
                        if (combatChecksumVotes.size() == activePeerCount(roster, disconnected)) {
                            if (new HashSet<String>(combatChecksumVotes.values()).size() != 1) {
                                throw new IOException("COMBAT DESYNC at combat " + activeCombatId + " seq " + awaitingCombatChecksumSeq);
                            }
                            broadcast(peers, journal, history, RunWire.combatCommitted(session, activeCombatId, awaitingCombatChecksumSeq, msg.hash), true);
                            awaitingCombatChecksumSeq = 0;
                            combatChecksumVotes.clear();
                            if (pendingEndCombat) {
                                pendingEndCombat = false;
                                PlayerActionQueues.Event endEv = PlayerActionQueues.Event.transition(
                                        nextCombatSeq++, activeCombatId, PlayerActionQueues.Kind.END_COMBAT, 0);
                                combatQueues.apply(endEv);
                                broadcast(peers, journal, history, RunWire.combatEvent(endEv), true);
                                awaitingCombatChecksumSeq = endEv.sequence;
                                combatEnded = true;
                            } else if (combatEnded) {
                                combatQueues = null;
                            }
                        }
                        break;
                    }

                    case RunWire.READY: {
                        if (awaitingCombatChecksumSeq != 0 || !session.equals(msg.sessionId)
                                || !item.player.equals(msg.playerId) || !finishedPeers.add(item.player)) {
                            throw new IOException("Invalid final READY from " + item.player);
                        }
                        break;
                    }

                    default:
                        throw new IOException("Unexpected RunWire kind in NativeRunRelay: " + msg.kind);
                }

                // Drain buffered combat commands/choices whenever combat is active and not waiting for checksums.
                if (combatQueues != null && awaitingCombatChecksumSeq == 0 && !combatEnded && !pendingEndCombat) {
                    while (!pendingCommands.isEmpty()) {
                        Command cmd = pendingCommands.removeFirst();
                        PlayerActionQueues.Event enq = PlayerActionQueues.Event.enqueue(nextCombatSeq++, activeCombatId, cmd);
                        combatQueues.apply(enq);
                        broadcast(peers, journal, history, RunWire.combatEvent(enq), true);
                    }
                    Iterator<PlayerChoice> it = pendingChoices.iterator();
                    while (it.hasNext()) {
                        PlayerChoice ch = it.next();
                        if (isWaitingChoice(combatQueues, ch.getActionSequence())) {
                            PlayerActionQueues.Event res = PlayerActionQueues.Event.resume(nextCombatSeq++, activeCombatId, ch);
                            combatQueues.apply(res);
                            broadcast(peers, journal, history, RunWire.combatEvent(res), true);
                            it.remove();
                        }
                    }
                    if (runningAction == 0) {
                        long nextAction = combatQueues.nextReadyAction();
                        if (nextAction != 0) {
                            PlayerActionQueues.Event begin = PlayerActionQueues.Event.transition(
                                    nextCombatSeq++, activeCombatId, PlayerActionQueues.Kind.BEGIN, nextAction);
                            combatQueues.apply(begin);
                            broadcast(peers, journal, history, RunWire.combatEvent(begin), true);
                            runningAction = nextAction;
                        }
                    }
                }
            }

            broadcast(peers, null, null, RunWire.ready(session, "done"), false);
            System.out.println("PASS NativeRunRelay for " + roster.size() + " peers (epochs=" + releasedEpochs.size() + ")");
        } catch (Exception error) {
            for (Socket peer : peers.values()) {
                try { RunWire.writeSocket(peer, RunWire.error("NATIVE_RUN_FAILED")); } catch (IOException ignored) { }
            }
            throw error;
        } finally {
            for (Socket peer : peers.values()) {
                try { peer.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static boolean allActivePresent(List<String> roster, Set<String> disconnected, Set<String> present) {
        for (String pid : roster) {
            if (!disconnected.contains(pid) && !present.contains(pid)) {
                return false;
            }
        }
        return true;
    }

    private static int activePeerCount(List<String> roster, Set<String> disconnected) {
        int n = 0;
        for (String pid : roster) {
            if (!disconnected.contains(pid)) { n++; }
        }
        return n;
    }

    private static RunWire resolveMapConsensus(List<String> roster, Set<String> disconnected,
                                               Map<String, String> votes, Map<String, RunWire> frames, String hostId) {
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        for (String pid : roster) {
            if (disconnected.contains(pid)) { continue; }
            String sig = votes.get(pid);
            if (sig != null) {
                Integer prev = counts.get(sig);
                counts.put(sig, prev == null ? 1 : prev + 1);
            }
        }
        String bestSig = null;
        int bestCount = -1;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                bestSig = e.getKey();
            }
        }
        // Tie-break deterministically in favor of Host's vote if tied for top count
        String hostVote = votes.get(hostId);
        if (hostVote != null && counts.containsKey(hostVote) && counts.get(hostVote) == bestCount) {
            bestSig = hostVote;
        }
        for (String pid : roster) {
            if (bestSig != null && bestSig.equals(votes.get(pid))) {
                return frames.get(pid);
            }
        }
        return frames.values().iterator().next();
    }

    private static void startPeerReader(final String id, final Socket socket, final BlockingQueue<Inbound> inbound) {
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    while (true) {
                        RunWire msg = RunWire.read(socket.getInputStream());
                        if (!inbound.offer(new Inbound(id, msg, null, socket, null))) {
                            throw new IOException("NativeRunRelay inbound queue full");
                        }
                    }
                } catch (Throwable err) {
                    try { inbound.put(new Inbound(id, null, err, socket, null)); } catch (InterruptedException ignored) { }
                }
            }
        }, "native-run-relay-" + id);
        reader.setDaemon(true);
        reader.start();
    }

    private static boolean isWaitingChoice(PlayerActionQueues queues, long actionId) {
        try { return queues.state(actionId) == PlayerActionQueues.State.WAITING_CHOICE; }
        catch (IllegalArgumentException unknown) { return false; }
    }

    private static void broadcast(Map<String, Socket> peers, OutputStream journal, List<RunWire> history,
                                  RunWire msg, boolean journaled) throws IOException {
        if (journaled) {
            if (journal != null) { RunWire.write(journal, msg); }
            if (history != null) { history.add(msg); }
        }
        for (Socket peer : new java.util.ArrayList<Socket>(peers.values())) {
            try { RunWire.writeSocket(peer, msg); }
            catch (IOException ignored) {
                if (history == null) { throw ignored; }
            }
        }
    }

    private static final class Inbound {
        final String player;
        final RunWire message;
        final Throwable error;
        final Socket sourceSocket;
        final Socket reconnectSocket;

        Inbound(String player, RunWire message, Throwable error, Socket sourceSocket, Socket reconnectSocket) {
            this.player = player; this.message = message; this.error = error;
            this.sourceSocket = sourceSocket; this.reconnectSocket = reconnectSocket;
        }

        static Inbound reconnect(String player, Socket socket) {
            return new Inbound(player, null, null, null, socket);
        }
    }
}
