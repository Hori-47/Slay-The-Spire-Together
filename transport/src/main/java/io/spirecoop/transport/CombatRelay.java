package io.spirecoop.transport;

import io.spirecoop.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Standalone two-peer integration coordinator. Fixed 2-4 player fixture, not a public lobby. */
public final class CombatRelay {
    private static final ThreadLocal<OutputStream> JOURNAL = new ThreadLocal<OutputStream>();
    public static void main(String[] args) throws Exception {
        if (args.length < 4 || args.length > 6) { throw new IllegalArgumentException("portFile session token contentHash [fixed|sandbox] [A,B,...]"); }
        final boolean sandbox = args.length >= 5 && "sandbox".equals(args[4]);
        final List<String> roster = args.length == 6 ? Arrays.asList(args[5].split(",", -1)) : Arrays.asList("A","B");
        if (roster.size()<2 || roster.size()>4 || (args.length>=5 && !("fixed".equals(args[4]) || sandbox))) { throw new IllegalArgumentException("Invalid relay configuration"); }
        for (int i=0;i<roster.size();i++) { if (!roster.get(i).equals(String.valueOf((char)('A'+i)))) { throw new IllegalArgumentException("Invalid roster order"); } }
        final String session = args[1];
        final BlockingQueue<Event> events = new ArrayBlockingQueue<Event>(256);
        Map<String, Socket> peers = new LinkedHashMap<String, Socket>();
        Path journal = Paths.get(args[0]).resolveSibling("replay.frames");
        try (OutputStream record = Files.newOutputStream(journal, StandardOpenOption.CREATE_NEW);
                ServerSocket server = new ServerSocket(0, roster.size(), InetAddress.getByName(System.getProperty("spirecoop.bindAddress", "127.0.0.1")))) {
            JOURNAL.set(record);
            server.setSoTimeout(sandbox ? 900000 : 90000);
            Path portFile = Paths.get(args[0]);
            Files.write(portFile, Integer.toString(server.getLocalPort()).getBytes(StandardCharsets.UTF_8));
            while (peers.size() < roster.size()) {
                final Socket socket = server.accept();
                socket.setSoTimeout(10000); socket.setTcpNoDelay(true);
                WireMessage hello;
                try { hello = BinaryCodec.read(socket.getInputStream()); }
                catch (IOException error) { socket.close(); throw error; }
                final String id = hello.getPlayerId();
                if (hello.getKind() != WireMessage.HELLO || !session.equals(hello.getSessionId())
                        || !args[2].equals(hello.getToken()) || !roster.contains(id)
                        || peers.containsKey(id) || hello.getHandshake().getProtocolVersion() != 1
                        || !"combat-fixture-v1".equals(hello.getHandshake().getModVersion())
                        || !args[3].equals(hello.getHandshake().getContentHash())) {
                    socket.close(); throw new IOException("Handshake rejected");
                }
                socket.setSoTimeout(sandbox ? 900000 : 90000);
                peers.put(id, socket);
                Thread reader = new Thread(new Runnable() { public void run() {
                    try { while (true) {
                        if (!events.offer(new Event(id, BinaryCodec.read(socket.getInputStream()), null))) {
                            throw new IOException("Relay input queue full");
                        }
                    } } catch (Throwable error) {
                        // Failure delivery cannot be dropped when the data queue is full.
                        try { events.put(new Event(id, null, error)); } catch (InterruptedException ignored) { }
                    }
                } }, "relay-" + id); reader.setDaemon(true); reader.start();
            }
            for (Map.Entry<String,Socket> peer : peers.entrySet()) {
                SocketFrames.write(peer.getValue(), WireMessage.ready(session, peer.getKey()));
            }
            HostSequencer order = new HostSequencer(session, roster);
            OrderedCommand active = null;
            ArrayDeque<OrderedCommand> pending = new ArrayDeque<OrderedCommand>();
            Set<String> finished = new HashSet<String>();
            Map<String,String> hashes = new HashMap<String,String>();
            Map<String,PlayerChoice> waits = new HashMap<String,PlayerChoice>();
            PlayerChoice selected = null;
            boolean confirmed = false;
            long committed = 0;
            while (sandbox ? finished.size() < roster.size() || active != null || !pending.isEmpty() : committed < 9) {
                Event event = events.poll(sandbox ? 900 : 90, TimeUnit.SECONDS);
                if (event == null || event.error != null) { throw new IOException("Peer lost or timed out", event == null ? null : event.error); }
                WireMessage message = event.message;
                switch (message.getKind()) {
                    case WireMessage.COMMAND:
                        if (!event.player.equals(message.getCommand().getPlayerId()) || finished.contains(event.player) || pending.size() >= 32) {
                            throw new IOException("Unexpected command owner/boundary");
                        }
                        long last = order.lastSequence();
                        OrderedCommand accepted = order.accept(message.getCommand());
                        if (accepted.getGlobalSequence() > last) { pending.addLast(accepted); }
                        break;
                    case WireMessage.READY:
                        if (!sandbox || committed == 0
                                || !session.equals(message.getSessionId()) || !event.player.equals(message.getPlayerId())
                                || !finished.add(event.player)) { throw new IOException("Invalid session end"); }
                        break;
                    case WireMessage.CHOICE_WAIT:
                        PlayerChoice wait = message.getChoice();
                        requireChoice(wait, active, session);
                        if (wait.getPayload().length != 0 || waits.put(event.player, wait) != null || confirmed) { throw new IOException("Invalid wait"); }
                        break;
                    case WireMessage.CHOICE:
                        requireChoice(message.getChoice(), active, session);
                        if (!event.player.equals(message.getChoice().getPlayerId()) || selected != null) { throw new IOException("Unauthorized/repeated choice"); }
                        selected = message.getChoice(); break;
                    case WireMessage.CHECKSUM:
                        if (active == null || !session.equals(message.getSessionId()) || !event.player.equals(message.getPlayerId())
                                || message.getSequence() != active.getGlobalSequence() || hashes.put(event.player, message.getHash()) != null
                                || (!waits.isEmpty() && !confirmed)) { throw new IOException("Invalid completion boundary"); }
                        if (hashes.size() == roster.size()) {
                            if (new HashSet<String>(hashes.values()).size()!=1) { throw new IOException("DESYNC at " + message.getSequence()); }
                            committed = message.getSequence();
                            broadcast(peers, WireMessage.checksum(session, "relay", committed, message.getHash()));
                            System.out.println("COMMITTED " + committed + " " + message.getHash());
                            active = null; hashes.clear(); waits.clear(); selected = null; confirmed = false;
                        }
                        break;
                    default: throw new IOException("Unexpected client frame");
                }
                if (!confirmed && selected != null && waits.size() == roster.size()) {
                    if (new HashSet<PlayerChoice>(waits.values()).size()!=1) { throw new IOException("Choice wait disagreement"); }
                    broadcast(peers, WireMessage.choice(WireMessage.CONFIRMED_CHOICE, selected)); confirmed = true;
                }
                if (active == null && !pending.isEmpty()) { active = pending.removeFirst(); broadcast(peers, WireMessage.ordered(active)); }
            }
            // Let both game threads consume the final confirmation before normal EOF.
            for (int i = finished.size(); i < roster.size(); i++) {
                Event end = events.poll(15, TimeUnit.SECONDS);
                if (end == null || end.error != null || end.message.getKind() != WireMessage.READY
                        || !session.equals(end.message.getSessionId()) || !end.player.equals(end.message.getPlayerId())
                        || !finished.add(end.player)) {
                    throw new IOException("Missing final acknowledgement");
                }
            }
            broadcast(peers, WireMessage.ready(session, "done"));
            System.out.println("PASS " + roster.size() + " independent game peers");
        } catch (Exception error) {
            for (Socket peer : peers.values()) { try { SocketFrames.write(peer, WireMessage.error("SESSION_FAILED")); } catch (IOException ignored) { } }
            throw error;
        } finally { JOURNAL.remove(); for (Socket peer : peers.values()) { try { peer.close(); } catch (IOException ignored) { } } }
    }
    private static void requireChoice(PlayerChoice choice, OrderedCommand active, String session) throws IOException {
        if (active == null || !session.equals(choice.getSessionId()) || choice.getActionSequence() != active.getGlobalSequence()
                || !choice.getPlayerId().equals(active.getCommand().getPlayerId()) || choice.getChoiceId() != 1) { throw new IOException("Invalid choice identity"); }
    }
    private static void broadcast(Map<String,Socket> peers, WireMessage message) throws IOException {
        if (message.getKind() == WireMessage.ORDERED || message.getKind() == WireMessage.CONFIRMED_CHOICE
                || message.getKind() == WireMessage.CHECKSUM) { BinaryCodec.write(JOURNAL.get(), message); }
        for (Socket peer : peers.values()) { SocketFrames.write(peer, message); }
    }
    private static final class Event {
        final String player; final WireMessage message; final Throwable error;
        Event(String player, WireMessage message, Throwable error) { this.player=player; this.message=message; this.error=error; }
    }
}
