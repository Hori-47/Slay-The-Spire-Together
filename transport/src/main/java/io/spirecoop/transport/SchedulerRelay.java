package io.spirecoop.transport;

import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;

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
 * Host-side lifecycle coordinator for multi-queue PlayerActionQueues sessions.
 * Waits for every replica to reach each PAUSE/COMPLETE boundary and verify SHA-256
 * state checksums before dispatching the next BEGIN or END_COMBAT event.
 * Buffers premature choices until their target action reaches WAITING_CHOICE.
 */
public final class SchedulerRelay {
    private static final int MAX_EVENTS = 4096;

    public static void main(String[] args) throws Exception {
        if (args.length < 4 || args.length > 6) {
            throw new IllegalArgumentException("portFile session token contentHash [combatId] [A,B,...]");
        }
        long combatId = args.length >= 5 ? Long.parseLong(args[4]) : 1L;
        List<String> roster = args.length == 6 ? Arrays.asList(args[5].split(",", -1)) : Arrays.asList("A", "B");
        run(Paths.get(args[0]), args[1], args[2], args[3], combatId, roster);
    }

    public static void run(Path portFile, final String session, final String token, final String contentHash,
                           final long combatId, final List<String> roster) throws Exception {
        if (combatId < 1 || roster.size() < 2 || roster.size() > 4) {
            throw new IllegalArgumentException("Invalid scheduler relay configuration");
        }
        for (int i = 0; i < roster.size(); i++) {
            if (!roster.get(i).equals(String.valueOf((char) ('A' + i)))) {
                throw new IllegalArgumentException("Invalid roster order");
            }
        }
        final BlockingQueue<Inbound> inbound = new ArrayBlockingQueue<Inbound>(512);
        Map<String, Socket> peers = new LinkedHashMap<String, Socket>();
        Path journalPath = portFile.resolveSibling("scheduler-replay.frames");
        try (OutputStream journal = Files.newOutputStream(journalPath, StandardOpenOption.CREATE_NEW);
             ServerSocket server = new ServerSocket(0, roster.size(),
                     InetAddress.getByName(System.getProperty("spirecoop.bindAddress", "127.0.0.1")))) {
            server.setSoTimeout(90000);
            Files.write(portFile, Integer.toString(server.getLocalPort()).getBytes(StandardCharsets.UTF_8));
            while (peers.size() < roster.size()) {
                final Socket socket = server.accept();
                socket.setSoTimeout(10000);
                socket.setTcpNoDelay(true);
                SchedulerWire hello;
                try {
                    hello = SchedulerWire.read(socket.getInputStream());
                } catch (IOException error) {
                    socket.close();
                    throw error;
                }
                final String id = hello.playerId;
                if (hello.kind != SchedulerWire.HELLO || !session.equals(hello.sessionId)
                        || !token.equals(hello.token) || !roster.contains(id)
                        || peers.containsKey(id)
                        || hello.handshake.getProtocolVersion() != SchedulerWire.PROTOCOL_VERSION
                        || !SchedulerWire.MOD_VERSION.equals(hello.handshake.getModVersion())
                        || !contentHash.equals(hello.handshake.getContentHash())) {
                    socket.close();
                    throw new IOException("Scheduler handshake rejected");
                }
                socket.setSoTimeout(120000);
                peers.put(id, socket);
                Thread reader = new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            while (true) {
                                SchedulerWire msg = SchedulerWire.read(socket.getInputStream());
                                if (!inbound.offer(new Inbound(id, msg, null))) {
                                    throw new IOException("Scheduler relay input queue full");
                                }
                            }
                        } catch (Throwable error) {
                            try {
                                inbound.put(new Inbound(id, null, error));
                            } catch (InterruptedException ignored) { }
                        }
                    }
                }, "scheduler-relay-" + id);
                reader.setDaemon(true);
                reader.start();
            }

            for (Map.Entry<String, Socket> peer : peers.entrySet()) {
                SchedulerWire.writeSocket(peer.getValue(), SchedulerWire.ready(session, peer.getKey()));
            }

            PlayerActionQueues authority = new PlayerActionQueues(session, combatId, roster, MAX_EVENTS);
            long nextSeq = 1;
            long runningAction = 0;
            long awaitingChecksumSeq = 0;
            boolean pendingEndCombat = false;
            boolean combatEnded = false;

            ArrayDeque<Command> pendingCommands = new ArrayDeque<Command>();
            ArrayDeque<PlayerChoice> pendingChoices = new ArrayDeque<PlayerChoice>();
            Map<String, PauseVote> pauseVotes = new HashMap<String, PauseVote>();
            Map<String, CompleteVote> completeVotes = new HashMap<String, CompleteVote>();
            Map<String, String> checksumVotes = new HashMap<String, String>();
            Set<String> finishedPeers = new HashSet<String>();

            while (finishedPeers.size() < roster.size()) {
                Inbound item = inbound.poll(90, TimeUnit.SECONDS);
                if (item == null || item.error != null) {
                    throw new IOException("Peer lost or timed out", item == null ? null : item.error);
                }
                SchedulerWire msg = item.message;
                switch (msg.kind) {
                    case SchedulerWire.COMMAND:
                        if (combatEnded || pendingEndCombat || !item.player.equals(msg.command.getPlayerId())
                                || !session.equals(msg.command.getSessionId()) || pendingCommands.size() >= 64) {
                            throw new IOException("Invalid or unexpected command from " + item.player);
                        }
                        pendingCommands.addLast(msg.command);
                        break;

                    case SchedulerWire.CHOICE:
                        if (combatEnded || pendingEndCombat || !item.player.equals(msg.choice.getPlayerId())
                                || !session.equals(msg.choice.getSessionId()) || pendingChoices.size() >= 64) {
                            throw new IOException("Invalid or unexpected choice from " + item.player);
                        }
                        pendingChoices.addLast(msg.choice);
                        break;

                    case SchedulerWire.PAUSE_REPORT:
                        if (runningAction == 0 || awaitingChecksumSeq != 0 || !session.equals(msg.sessionId)
                                || !item.player.equals(msg.playerId) || msg.actionId != runningAction
                                || !completeVotes.isEmpty()) {
                            throw new IOException("Invalid PAUSE_REPORT from " + item.player);
                        }
                        PauseVote pv = new PauseVote(msg.actionId, msg.choiceId, msg.choiceOwner);
                        if (pauseVotes.put(item.player, pv) != null) {
                            throw new IOException("Duplicate PAUSE_REPORT from " + item.player);
                        }
                        if (pauseVotes.size() == roster.size()) {
                            if (new HashSet<PauseVote>(pauseVotes.values()).size() != 1) {
                                throw new IOException("PAUSE_REPORT disagreement across peers");
                            }
                            PlayerActionQueues.Event pauseEvent = PlayerActionQueues.Event.pause(
                                    nextSeq++, combatId, pv.actionId, pv.choiceId, pv.choiceOwner);
                            authority.apply(pauseEvent);
                            broadcast(peers, journal, SchedulerWire.event(pauseEvent));
                            runningAction = 0;
                            awaitingChecksumSeq = pauseEvent.sequence;
                            pauseVotes.clear();
                        }
                        break;

                    case SchedulerWire.COMPLETE_REPORT:
                        if (runningAction == 0 || awaitingChecksumSeq != 0 || !session.equals(msg.sessionId)
                                || !item.player.equals(msg.playerId) || msg.actionId != runningAction
                                || !pauseVotes.isEmpty()) {
                            throw new IOException("Invalid COMPLETE_REPORT from " + item.player);
                        }
                        CompleteVote cv = new CompleteVote(msg.actionId, msg.combatOver);
                        if (completeVotes.put(item.player, cv) != null) {
                            throw new IOException("Duplicate COMPLETE_REPORT from " + item.player);
                        }
                        if (completeVotes.size() == roster.size()) {
                            if (new HashSet<CompleteVote>(completeVotes.values()).size() != 1) {
                                throw new IOException("COMPLETE_REPORT disagreement across peers");
                            }
                            PlayerActionQueues.Event completeEvent = PlayerActionQueues.Event.transition(
                                    nextSeq++, combatId, PlayerActionQueues.Kind.COMPLETE, cv.actionId);
                            authority.apply(completeEvent);
                            broadcast(peers, journal, SchedulerWire.event(completeEvent));
                            runningAction = 0;
                            awaitingChecksumSeq = completeEvent.sequence;
                            pendingEndCombat = cv.combatOver;
                            completeVotes.clear();
                        }
                        break;

                    case SchedulerWire.CHECKSUM:
                        if (awaitingChecksumSeq == 0 || !session.equals(msg.sessionId)
                                || !item.player.equals(msg.playerId) || msg.sequence != awaitingChecksumSeq) {
                            throw new IOException("Unexpected CHECKSUM from " + item.player);
                        }
                        if (checksumVotes.put(item.player, msg.hash) != null) {
                            throw new IOException("Duplicate CHECKSUM from " + item.player);
                        }
                        if (checksumVotes.size() == roster.size()) {
                            if (new HashSet<String>(checksumVotes.values()).size() != 1) {
                                throw new IOException("DESYNC at event " + awaitingChecksumSeq);
                            }
                            long committedSeq = awaitingChecksumSeq;
                            String committedHash = msg.hash;
                            broadcast(peers, journal, SchedulerWire.committed(session, committedSeq, committedHash));
                            System.out.println("SCHED_COMMITTED " + committedSeq + " " + committedHash);
                            awaitingChecksumSeq = 0;
                            checksumVotes.clear();
                            if (pendingEndCombat) {
                                pendingEndCombat = false;
                                PlayerActionQueues.Event endEvent = PlayerActionQueues.Event.transition(
                                        nextSeq++, combatId, PlayerActionQueues.Kind.END_COMBAT, 0);
                                authority.apply(endEvent);
                                broadcast(peers, journal, SchedulerWire.event(endEvent));
                                awaitingChecksumSeq = endEvent.sequence;
                                combatEnded = true;
                            }
                        }
                        break;

                    case SchedulerWire.READY:
                        if (!combatEnded || awaitingChecksumSeq != 0 || !session.equals(msg.sessionId)
                                || !item.player.equals(msg.playerId) || !finishedPeers.add(item.player)) {
                            throw new IOException("Invalid final READY from " + item.player);
                        }
                        break;

                    default:
                        throw new IOException("Unexpected scheduler frame kind: " + msg.kind);
                }

                // Drain buffered commands and choices whenever we are not waiting for boundary checksums.
                if (awaitingChecksumSeq == 0 && !combatEnded && !pendingEndCombat) {
                    while (!pendingCommands.isEmpty()) {
                        Command cmd = pendingCommands.removeFirst();
                        PlayerActionQueues.Event enq = PlayerActionQueues.Event.enqueue(nextSeq++, combatId, cmd);
                        authority.apply(enq);
                        broadcast(peers, journal, SchedulerWire.event(enq));
                    }
                    Iterator<PlayerChoice> it = pendingChoices.iterator();
                    while (it.hasNext()) {
                        PlayerChoice ch = it.next();
                        if (isWaitingChoice(authority, ch.getActionSequence())) {
                            PlayerActionQueues.Event res = PlayerActionQueues.Event.resume(nextSeq++, combatId, ch);
                            authority.apply(res);
                            broadcast(peers, journal, SchedulerWire.event(res));
                            it.remove();
                        }
                    }
                    if (runningAction == 0) {
                        long nextAction = authority.nextReadyAction();
                        if (nextAction != 0) {
                            PlayerActionQueues.Event begin = PlayerActionQueues.Event.transition(
                                    nextSeq++, combatId, PlayerActionQueues.Kind.BEGIN, nextAction);
                            authority.apply(begin);
                            broadcast(peers, journal, SchedulerWire.event(begin));
                            runningAction = nextAction;
                        }
                    }
                }
            }

            broadcast(peers, null, SchedulerWire.ready(session, "done"));
            System.out.println("PASS scheduler relay for " + roster.size() + " peers");
        } catch (Exception error) {
            for (Socket peer : peers.values()) {
                try { SchedulerWire.writeSocket(peer, SchedulerWire.error("SESSION_FAILED")); } catch (IOException ignored) { }
            }
            throw error;
        } finally {
            for (Socket peer : peers.values()) {
                try { peer.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static boolean isWaitingChoice(PlayerActionQueues authority, long actionId) {
        try {
            return authority.state(actionId) == PlayerActionQueues.State.WAITING_CHOICE;
        } catch (IllegalArgumentException unknown) {
            return false;
        }
    }

    private static void broadcast(Map<String, Socket> peers, OutputStream journal, SchedulerWire msg) throws IOException {
        if (journal != null && (msg.kind == SchedulerWire.EVENT || msg.kind == SchedulerWire.COMMITTED)) {
            SchedulerWire.write(journal, msg);
        }
        for (Socket peer : peers.values()) {
            SchedulerWire.writeSocket(peer, msg);
        }
    }

    private static final class Inbound {
        final String player;
        final SchedulerWire message;
        final Throwable error;

        Inbound(String player, SchedulerWire message, Throwable error) {
            this.player = player;
            this.message = message;
            this.error = error;
        }
    }

    private static final class PauseVote {
        final long actionId;
        final long choiceId;
        final String choiceOwner;

        PauseVote(long actionId, long choiceId, String choiceOwner) {
            this.actionId = actionId;
            this.choiceId = choiceId;
            this.choiceOwner = choiceOwner;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof PauseVote)) { return false; }
            PauseVote other = (PauseVote) o;
            return actionId == other.actionId && choiceId == other.choiceId && choiceOwner.equals(other.choiceOwner);
        }

        @Override public int hashCode() {
            return Long.valueOf(actionId).hashCode() * 31 + Long.valueOf(choiceId).hashCode() * 17 + choiceOwner.hashCode();
        }
    }

    private static final class CompleteVote {
        final long actionId;
        final boolean combatOver;

        CompleteVote(long actionId, boolean combatOver) {
            this.actionId = actionId;
            this.combatOver = combatOver;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof CompleteVote)) { return false; }
            CompleteVote other = (CompleteVote) o;
            return actionId == other.actionId && combatOver == other.combatOver;
        }

        @Override public int hashCode() {
            return Long.valueOf(actionId).hashCode() * 31 + (combatOver ? 1 : 0);
        }
    }
}
