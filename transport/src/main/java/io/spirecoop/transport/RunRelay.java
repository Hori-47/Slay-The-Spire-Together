package io.spirecoop.transport;

import io.spirecoop.core.Checksums;
import io.spirecoop.core.Command;
import io.spirecoop.core.CoopRunState;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.RunEvent;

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
 * Unified single-connection Host Coordinator for a complete STS2-style cooperative run.
 * Coordinates outer-run events (Lobby -> Map Voting -> Room Travel -> Rewards/Rest/Shop/Treasure/Event)
 * AND embedded multi-queue combat (PlayerActionQueues) over the same persistent TCP sockets,
 * verifying SHA-256 checksums at every room transition and every combat pause/complete/end boundary,
 * and recording a single unified run-replay.frames journal.
 */
public final class RunRelay {
    private static final int MAX_COMBAT_EVENTS = 4096;

    public static void main(String[] args) throws Exception {
        if (args.length < 4 || args.length > 6) {
            throw new IllegalArgumentException("portFile session token contentHash [seed] [A,B,...]");
        }
        long seed = args.length >= 5 ? Long.parseLong(args[4]) : 20261225L;
        List<String> roster = args.length == 6 ? Arrays.asList(args[5].split(",", -1)) : Arrays.asList("A", "B");
        run(Paths.get(args[0]), args[1], args[2], args[3], seed, roster);
    }

    public static void run(Path portFile, final String session, final String token, final String contentHash,
                           final long seed, final List<String> roster) throws Exception {
        int targetActs = Integer.parseInt(System.getProperty("spirecoop.targetActs", "1"));
        int ascensionLevel = Integer.parseInt(System.getProperty("spirecoop.ascension", "0"));
        CoopRunState.MapMode mapMode = "vanilla15".equalsIgnoreCase(System.getProperty("spirecoop.mapMode", "compact"))
                ? CoopRunState.MapMode.VANILLA_15 : CoopRunState.MapMode.COMPACT;
        String bind = System.getProperty("spirecoop.bindAddress", "127.0.0.1");
        int preferredPort = Integer.parseInt(System.getProperty("spirecoop.preferredPort", "0"));
        String loadSavePath = System.getProperty("spirecoop.loadSaveFile", "");
        String saveOutPath = System.getProperty("spirecoop.saveOutFile", "");
        boolean allowReconnect = Boolean.parseBoolean(System.getProperty("spirecoop.allowReconnect", "false"));
        run(portFile, bind, preferredPort, session, token, contentHash, seed, roster,
                targetActs, mapMode, ascensionLevel, loadSavePath, saveOutPath, allowReconnect);
    }

    public static void run(Path portFile, final String bindAddress, final int preferredPort,
                           final String session, final String token, final String contentHash,
                           final long seed, final List<String> roster, final int targetActs,
                           final CoopRunState.MapMode mapMode, final String loadSavePath,
                           final String saveOutPath, final boolean allowReconnect) throws Exception {
        run(portFile, bindAddress, preferredPort, session, token, contentHash, seed, roster,
                targetActs, mapMode, 0, loadSavePath, saveOutPath, allowReconnect);
    }

    public static void run(Path portFile, final String bindAddress, final int preferredPort,
                           final String session, final String token, final String contentHash,
                           final long seed, final List<String> roster, final int targetActs,
                           final CoopRunState.MapMode mapMode, final int ascensionLevel,
                           final String loadSavePath, final String saveOutPath, final boolean allowReconnect) throws Exception {
        if (roster.size() < 2 || roster.size() > 4) {
            throw new IllegalArgumentException("Invalid roster size");
        }
        final BlockingQueue<Inbound> inbound = new ArrayBlockingQueue<Inbound>(1024);
        final Map<String, Socket> peers = new LinkedHashMap<String, Socket>();
        final Set<String> disconnected = new HashSet<String>();
        final List<RunWire> history = new java.util.ArrayList<RunWire>();
        final Path journalPath = portFile.resolveSibling("run-replay.frames");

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
                    throw new IOException("RunRelay handshake rejected");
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
                }, "run-relay-reconnect-accept");
                acceptor.setDaemon(true);
                acceptor.start();
            }

            final byte[] initialSaveBytes = !loadSavePath.isEmpty() ? Files.readAllBytes(Paths.get(loadSavePath)) : null;
            for (Map.Entry<String, Socket> peer : peers.entrySet()) {
                if (allowReconnect && initialSaveBytes != null) {
                    RunWire.writeSocket(peer.getValue(), RunWire.saveSnapshot(session, initialSaveBytes));
                }
                RunWire.writeSocket(peer.getValue(), RunWire.ready(session, peer.getKey()));
            }

            CoopRunState runState = initialSaveBytes != null
                    ? CoopRunState.loadSave(initialSaveBytes, session)
                    : new CoopRunState(session, roster, targetActs, mapMode, ascensionLevel);
            long nextRunSeq = 1;
            long awaitingRunChecksumSeq = 0;
            ArrayDeque<Inbound> pendingRunProposals = new ArrayDeque<Inbound>();
            Map<String, String> runChecksumVotes = new HashMap<String, String>();
            Map<String, String> combatResultVotes = new HashMap<String, String>();
            RunEvent agreedCombatResult = null;
            Set<String> finishedPeers = new HashSet<String>();

            // Embedded active combat state (non-null only when runState.phase() == COMBAT)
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

            while (finishedPeers.size() < roster.size()) {
                Inbound item = inbound.poll(150, TimeUnit.SECONDS);
                if (item == null) {
                    throw new IOException("RunRelay timed out waiting for peers");
                }
                if (item.reconnectSocket != null) {
                    Socket old = peers.remove(item.player);
                    if (old != null) { try { old.close(); } catch (IOException ignored) { } }
                    Socket ns = item.reconnectSocket;
                    try {
                        if (initialSaveBytes != null) {
                            RunWire.writeSocket(ns, RunWire.saveSnapshot(session, initialSaveBytes));
                        }
                        RunWire.writeSocket(ns, RunWire.catchupBegin(session, item.player));
                        for (RunWire hist : history) {
                            RunWire.writeSocket(ns, hist);
                        }
                        RunWire.writeSocket(ns, RunWire.catchupEnd(session, item.player));
                        RunWire.writeSocket(ns, RunWire.ready(session, item.player));
                        peers.put(item.player, ns);
                        disconnected.remove(item.player);
                        startPeerReader(item.player, ns, inbound);
                        System.out.println("RECONNECTED peer " + item.player + " (replayed " + history.size() + " frames)");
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
                            System.out.println("DISCONNECTED peer " + item.player + " (awaiting reconnect)");
                        }
                        continue;
                    }
                    throw new IOException("Peer lost or timed out", item.error);
                }
                RunWire msg = item.message;

                switch (msg.kind) {
                    case RunWire.RUN_PROPOSE: {
                        if (runState.phase() == CoopRunState.Phase.COMBAT || pendingRunProposals.size() >= 128) {
                            throw new IOException("RUN_PROPOSE during active combat or queue full");
                        }
                        if (!item.player.equals(msg.runEvent.playerId)) {
                            throw new IOException("RUN_PROPOSE player ownership mismatch");
                        }
                        pendingRunProposals.addLast(item);
                        break;
                    }

                    case RunWire.RUN_CHECKSUM: {
                        if (awaitingRunChecksumSeq == 0 || !session.equals(msg.sessionId)
                                || !item.player.equals(msg.playerId) || msg.sequence != awaitingRunChecksumSeq) {
                            throw new IOException("Unexpected RUN_CHECKSUM from " + item.player);
                        }
                        if (runChecksumVotes.put(item.player, msg.hash) != null) {
                            throw new IOException("Duplicate RUN_CHECKSUM from " + item.player);
                        }
                        if (runChecksumVotes.size() == roster.size()) {
                            String authorityHash = Checksums.sha256(runState.canonicalBytes());
                            for (String h : runChecksumVotes.values()) {
                                if (!authorityHash.equals(h)) {
                                    throw new IOException("RUN DESYNC at run seq " + awaitingRunChecksumSeq);
                                }
                            }
                            broadcast(peers, journal, history, RunWire.runCommitted(session, awaitingRunChecksumSeq, authorityHash));
                            System.out.println("RUN_COMMITTED " + awaitingRunChecksumSeq + " " + runState.phase() + " " + authorityHash);
                            if (!saveOutPath.isEmpty() && runState.phase() == CoopRunState.Phase.MAP_SELECT) {
                                Path dst = Paths.get(saveOutPath);
                                Files.write(dst, runState.exportSave());
                            }
                            awaitingRunChecksumSeq = 0;
                            runChecksumVotes.clear();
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
                        if (pauseVotes.size() == roster.size()) {
                            if (new HashSet<String>(pauseVotes.values()).size() != 1) {
                                throw new IOException("COMBAT_PAUSE_REPORT disagreement");
                            }
                            PlayerActionQueues.Event pauseEv = PlayerActionQueues.Event.pause(
                                    nextCombatSeq++, activeCombatId, votedPauseAction, votedPauseChoice, votedPauseOwner);
                            combatQueues.apply(pauseEv);
                            broadcast(peers, journal, history, RunWire.combatEvent(pauseEv));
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
                        if (completeVotes.size() == roster.size()) {
                            if (new HashSet<String>(completeVotes.values()).size() != 1) {
                                throw new IOException("COMBAT_COMPLETE_REPORT disagreement");
                            }
                            PlayerActionQueues.Event compEv = PlayerActionQueues.Event.transition(
                                    nextCombatSeq++, activeCombatId, PlayerActionQueues.Kind.COMPLETE, votedCompleteAction);
                            combatQueues.apply(compEv);
                            broadcast(peers, journal, history, RunWire.combatEvent(compEv));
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
                        if (combatChecksumVotes.size() == roster.size()) {
                            if (new HashSet<String>(combatChecksumVotes.values()).size() != 1) {
                                throw new IOException("COMBAT DESYNC at combat " + activeCombatId + " seq " + awaitingCombatChecksumSeq);
                            }
                            broadcast(peers, journal, history, RunWire.combatCommitted(session, activeCombatId, awaitingCombatChecksumSeq, msg.hash));
                            awaitingCombatChecksumSeq = 0;
                            combatChecksumVotes.clear();
                            if (pendingEndCombat) {
                                pendingEndCombat = false;
                                PlayerActionQueues.Event endEv = PlayerActionQueues.Event.transition(
                                        nextCombatSeq++, activeCombatId, PlayerActionQueues.Kind.END_COMBAT, 0);
                                combatQueues.apply(endEv);
                                broadcast(peers, journal, history, RunWire.combatEvent(endEv));
                                awaitingCombatChecksumSeq = endEv.sequence;
                                combatEnded = true;
                            }
                        }
                        break;
                    }

                    case RunWire.COMBAT_RESULT_REPORT: {
                        if (combatQueues == null || !combatEnded || awaitingCombatChecksumSeq != 0
                                || msg.runEvent.longArg != activeCombatId) {
                            throw new IOException("Invalid COMBAT_RESULT_REPORT from " + item.player);
                        }
                        RunEvent normalized = RunEvent.combatResult(1L, msg.runEvent.longArg, msg.runEvent.boolArg,
                                msg.runEvent.textArg, msg.runEvent.playerHp, msg.runEvent.playerPotions,
                                msg.runEvent.playerMaxHp, msg.runEvent.playerGold, msg.runEvent.playerDeckSnapshots);
                        String sig = Checksums.sha256(normalized.canonicalBytes());
                        if (combatResultVotes.put(item.player, sig) != null) { throw new IOException("Duplicate COMBAT_RESULT_REPORT"); }
                        agreedCombatResult = normalized;
                        if (combatResultVotes.size() == roster.size()) {
                            if (new HashSet<String>(combatResultVotes.values()).size() != 1) {
                                throw new IOException("COMBAT_RESULT_REPORT disagreement across peers");
                            }
                            RunEvent confirmed = RunEvent.combatResult(nextRunSeq++, agreedCombatResult.longArg,
                                    agreedCombatResult.boolArg, agreedCombatResult.textArg,
                                    agreedCombatResult.playerHp, agreedCombatResult.playerPotions,
                                    agreedCombatResult.playerMaxHp, agreedCombatResult.playerGold,
                                    agreedCombatResult.playerDeckSnapshots);
                            runState.apply(confirmed);
                            broadcast(peers, journal, history, RunWire.runEvent(confirmed));
                            awaitingRunChecksumSeq = confirmed.sequence;
                            runChecksumVotes.clear();
                            combatResultVotes.clear();
                            if (runState.phase() == CoopRunState.Phase.COMBAT) {
                                // A20 Act 3 Double Boss immediate transition
                                activeCombatId = runState.combatCounter();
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
                                agreedCombatResult = null;
                            } else {
                                combatQueues = null;
                            }
                        }
                        break;
                    }

                    case RunWire.READY: {
                        if (awaitingRunChecksumSeq != 0 || awaitingCombatChecksumSeq != 0
                                || !session.equals(msg.sessionId) || !item.player.equals(msg.playerId)
                                || !finishedPeers.add(item.player)) {
                            throw new IOException("Invalid final READY from " + item.player);
                        }
                        break;
                    }

                    default:
                        throw new IOException("Unexpected RunWire kind: " + msg.kind);
                }

                // Drain buffered outer-run proposals whenever not waiting for run checksums or inside combat.
                while (awaitingRunChecksumSeq == 0 && runState.phase() != CoopRunState.Phase.COMBAT
                        && !pendingRunProposals.isEmpty()) {
                    Inbound prop = pendingRunProposals.removeFirst();
                    RunEvent confirmed = assignSequence(nextRunSeq++, prop.message.runEvent);
                    CoopRunState.Phase beforePhase = runState.phase();
                    runState.apply(confirmed);
                    broadcast(peers, journal, history, RunWire.runEvent(confirmed));
                    boolean needsRunChecksum = false;
                    if (runState.phase() == CoopRunState.Phase.LOBBY && runState.allLobbyReady()) {
                        RunEvent start = RunEvent.startRun(nextRunSeq++, seed);
                        runState.apply(start);
                        broadcast(peers, journal, history, RunWire.runEvent(start));
                        needsRunChecksum = true;
                    } else if (runState.phase() == CoopRunState.Phase.MAP_SELECT && runState.allVoted()) {
                        String winner = runState.resolveVotedNode();
                        RunEvent travel = RunEvent.mapTravel(nextRunSeq++, winner);
                        runState.apply(travel);
                        broadcast(peers, journal, history, RunWire.runEvent(travel));
                        needsRunChecksum = true;
                        if (runState.phase() == CoopRunState.Phase.COMBAT) {
                            activeCombatId = runState.combatCounter();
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
                            combatResultVotes.clear();
                            agreedCombatResult = null;
                        }
                    } else if (beforePhase != CoopRunState.Phase.MAP_SELECT
                            && runState.phase() == CoopRunState.Phase.MAP_SELECT) {
                        needsRunChecksum = true;
                    }
                    if (needsRunChecksum) {
                        awaitingRunChecksumSeq = runState.acceptedSequence();
                        runChecksumVotes.clear();
                    }
                }

                // Drain buffered combat commands/choices whenever combat is active and not waiting for checksums.
                if (combatQueues != null && awaitingRunChecksumSeq == 0 && awaitingCombatChecksumSeq == 0
                        && !combatEnded && !pendingEndCombat) {
                    while (!pendingCommands.isEmpty()) {
                        Command cmd = pendingCommands.removeFirst();
                        PlayerActionQueues.Event enq = PlayerActionQueues.Event.enqueue(nextCombatSeq++, activeCombatId, cmd);
                        combatQueues.apply(enq);
                        broadcast(peers, journal, history, RunWire.combatEvent(enq));
                    }
                    Iterator<PlayerChoice> it = pendingChoices.iterator();
                    while (it.hasNext()) {
                        PlayerChoice ch = it.next();
                        if (isWaitingChoice(combatQueues, ch.getActionSequence())) {
                            PlayerActionQueues.Event res = PlayerActionQueues.Event.resume(nextCombatSeq++, activeCombatId, ch);
                            combatQueues.apply(res);
                            broadcast(peers, journal, history, RunWire.combatEvent(res));
                            it.remove();
                        }
                    }
                    if (runningAction == 0) {
                        long nextAction = combatQueues.nextReadyAction();
                        if (nextAction != 0) {
                            PlayerActionQueues.Event begin = PlayerActionQueues.Event.transition(
                                    nextCombatSeq++, activeCombatId, PlayerActionQueues.Kind.BEGIN, nextAction);
                            combatQueues.apply(begin);
                            broadcast(peers, journal, history, RunWire.combatEvent(begin));
                            runningAction = nextAction;
                        }
                    }
                }
            }

            broadcast(peers, null, null, RunWire.ready(session, "done"));
            System.out.println("PASS RunRelay for " + roster.size() + " peers (final phase=" + runState.phase() + ")");
        } catch (Exception error) {
            for (Socket peer : peers.values()) {
                try { RunWire.writeSocket(peer, RunWire.error("RUN_SESSION_FAILED")); } catch (IOException ignored) { }
            }
            throw error;
        } finally {
            for (Socket peer : peers.values()) {
                try { peer.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static void startPeerReader(final String id, final Socket socket, final BlockingQueue<Inbound> inbound) {
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    while (true) {
                        RunWire msg = RunWire.read(socket.getInputStream());
                        if (!inbound.offer(new Inbound(id, msg, null, socket, null))) {
                            throw new IOException("RunRelay inbound queue full");
                        }
                    }
                } catch (Throwable err) {
                    try { inbound.put(new Inbound(id, null, err, socket, null)); } catch (InterruptedException ignored) { }
                }
            }
        }, "run-relay-" + id);
        reader.setDaemon(true);
        reader.start();
    }

    private static RunEvent assignSequence(long seq, RunEvent p) {
        switch (p.kind) {
            case SELECT_CHARACTER: return RunEvent.selectCharacter(seq, p.playerId, p.textArg);
            case LOBBY_READY: return RunEvent.lobbyReady(seq, p.playerId, p.boolArg);
            case MAP_VOTE: return RunEvent.mapVote(seq, p.playerId, p.textArg);
            case CLAIM_GOLD: return RunEvent.claimGold(seq, p.playerId);
            case CLAIM_CARD: return RunEvent.claimCard(seq, p.playerId, p.intArg);
            case CLAIM_POTION: return RunEvent.claimPotion(seq, p.playerId, p.boolArg);
            case CLAIM_RELIC_REWARD: return RunEvent.claimRelicReward(seq, p.playerId, p.boolArg);
            case CLAIM_BOSS_RELIC: return RunEvent.claimBossRelic(seq, p.playerId, p.intArg);
            case REST_ACTION: return RunEvent.restAction(seq, p.playerId, p.textArg, p.textArg2);
            case SHOP_BUY: return RunEvent.shopBuy(seq, p.playerId, p.intArg);
            case SHOP_REMOVE: return RunEvent.shopRemove(seq, p.playerId, p.textArg);
            case CLAIM_TREASURE: return RunEvent.claimTreasure(seq, p.playerId);
            case CLAIM_SAPPHIRE_KEY: return RunEvent.claimSapphireKey(seq, p.playerId);
            case EVENT_CHOOSE: return RunEvent.eventChoose(seq, p.playerId, p.intArg, p.textArg);
            case LEAVE_ROOM: return RunEvent.leaveRoom(seq, p.playerId);
            default: throw new IllegalArgumentException("Clients cannot directly propose " + p.kind);
        }
    }

    private static boolean isWaitingChoice(PlayerActionQueues queues, long actionId) {
        try { return queues.state(actionId) == PlayerActionQueues.State.WAITING_CHOICE; }
        catch (IllegalArgumentException unknown) { return false; }
    }

    private static void broadcast(Map<String, Socket> peers, OutputStream journal, List<RunWire> history, RunWire msg) throws IOException {
        boolean journaled = msg.kind == RunWire.RUN_EVENT || msg.kind == RunWire.RUN_COMMITTED
                || msg.kind == RunWire.COMBAT_EVENT || msg.kind == RunWire.COMBAT_COMMITTED;
        if (journaled) {
            if (journal != null) { RunWire.write(journal, msg); }
            if (history != null) { history.add(msg); }
        }
        for (Socket peer : new java.util.ArrayList<Socket>(peers.values())) {
            try { RunWire.writeSocket(peer, msg); }
            catch (IOException ignored) {
                // Reader thread will report disconnect cleanly when allowReconnect is enabled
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
