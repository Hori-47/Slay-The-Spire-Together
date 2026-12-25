package io.spirecoop.transport;

import io.spirecoop.core.Command;
import io.spirecoop.core.Handshake;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.RunEvent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Unified single-connection framed TCP protocol carrying BOTH outer-run RunEvents
 * (Lobby, Map, Rewards, Rest, Shop, Treasure, Event) AND inner-combat multi-queue
 * PlayerActionQueues events without reconnecting between floors.
 */
public final class RunWire {
    public static final int HELLO = 1;
    public static final int READY = 2;
    public static final int RUN_PROPOSE = 3;
    public static final int RUN_EVENT = 4;
    public static final int RUN_CHECKSUM = 5;
    public static final int RUN_COMMITTED = 6;
    public static final int COMBAT_COMMAND = 7;
    public static final int COMBAT_CHOICE = 8;
    public static final int COMBAT_PAUSE_REPORT = 9;
    public static final int COMBAT_COMPLETE_REPORT = 10;
    public static final int COMBAT_CHECKSUM = 11;
    public static final int COMBAT_EVENT = 12;
    public static final int COMBAT_COMMITTED = 13;
    public static final int COMBAT_RESULT_REPORT = 14;
    public static final int ERROR = 15;
    public static final int CATCHUP_BEGIN = 16;
    public static final int CATCHUP_END = 17;
    public static final int SAVE_SNAPSHOT = 18;
    public static final int SYNC_PLAYER_DATA = 19;
    public static final int SYNC_RNG = 20;
    public static final int NATIVE_MAP_VOTE = 21;
    public static final int NATIVE_MAP_COMMIT = 22;
    public static final int NATIVE_ROOM_READY = 23;

    public static final int PROTOCOL_VERSION = 5;
    public static final String MOD_VERSION = "coop-run-v1";

    private static final int MAGIC = 0x52554e31;
    private static final int MAX_FRAME = 128 * 1024;
    private static final long WRITE_TIMEOUT_MS = 2000L;
    private static final Timer TIMEOUTS = new Timer("spirecoop-run-write-timeout", true);

    public final int kind;
    public final String sessionId;
    public final String playerId;
    public final String token;
    public final Handshake handshake;
    public final RunEvent runEvent;
    public final Command command;
    public final PlayerChoice choice;
    public final PlayerActionQueues.Event combatEvent;
    public final long combatId;
    public final long actionId;
    public final long choiceId;
    public final String choiceOwner;
    public final boolean flag;
    public final long sequence;
    public final String hash;
    public final String error;
    public final byte[] rawBytes;

    private RunWire(int kind, String sessionId, String playerId, String token, Handshake handshake,
                    RunEvent runEvent, Command command, PlayerChoice choice, PlayerActionQueues.Event combatEvent,
                    long combatId, long actionId, long choiceId, String choiceOwner, boolean flag,
                    long sequence, String hash, String error) {
        this(kind, sessionId, playerId, token, handshake, runEvent, command, choice, combatEvent,
                combatId, actionId, choiceId, choiceOwner, flag, sequence, hash, error, null);
    }

    private RunWire(int kind, String sessionId, String playerId, String token, Handshake handshake,
                    RunEvent runEvent, Command command, PlayerChoice choice, PlayerActionQueues.Event combatEvent,
                    long combatId, long actionId, long choiceId, String choiceOwner, boolean flag,
                    long sequence, String hash, String error, byte[] rawBytes) {
        this.kind = kind;
        this.sessionId = sessionId;
        this.playerId = playerId;
        this.token = token;
        this.handshake = handshake;
        this.runEvent = runEvent;
        this.command = command;
        this.choice = choice;
        this.combatEvent = combatEvent;
        this.combatId = combatId;
        this.actionId = actionId;
        this.choiceId = choiceId;
        this.choiceOwner = choiceOwner;
        this.flag = flag;
        this.sequence = sequence;
        this.hash = hash;
        this.error = error;
        this.rawBytes = rawBytes == null ? null : rawBytes.clone();
    }

    public static RunWire hello(String session, String player, String token, Handshake handshake) {
        return new RunWire(HELLO, WireMessage.identifier(session), WireMessage.identifier(player),
                WireMessage.identifier(token), handshake, null, null, null, null, 0, 0, 0, null, false, 0, null, null);
    }

    public static RunWire ready(String session, String player) {
        return new RunWire(READY, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, 0, 0, 0, null, false, 0, null, null);
    }

    public static RunWire runPropose(String session, String player, RunEvent proposal) {
        if (proposal == null) { throw new IllegalArgumentException("Missing proposal"); }
        return new RunWire(RUN_PROPOSE, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, proposal, null, null, null, 0, 0, 0, null, false, proposal.sequence, null, null);
    }

    public static RunWire runEvent(RunEvent event) {
        if (event == null) { throw new IllegalArgumentException("Missing run event"); }
        return new RunWire(RUN_EVENT, null, null, null, null, event, null, null, null,
                0, 0, 0, null, false, event.sequence, null, null);
    }

    public static RunWire runChecksum(String session, String player, long seq, String hash) {
        return new RunWire(RUN_CHECKSUM, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, 0, 0, 0, null, false, seq, checkedHash(hash), null);
    }

    public static RunWire runCommitted(String session, long seq, String hash) {
        return new RunWire(RUN_COMMITTED, WireMessage.identifier(session), "relay",
                null, null, null, null, null, null, 0, 0, 0, null, false, seq, checkedHash(hash), null);
    }

    public static RunWire combatCommand(Command command) {
        return new RunWire(COMBAT_COMMAND, command.getSessionId(), command.getPlayerId(),
                null, null, null, command, null, null, 0, 0, 0, null, false, 0, null, null);
    }

    public static RunWire combatChoice(PlayerChoice choice) {
        return new RunWire(COMBAT_CHOICE, choice.getSessionId(), choice.getPlayerId(),
                null, null, null, null, choice, null, 0, choice.getActionSequence(), choice.getChoiceId(),
                choice.getPlayerId(), false, 0, null, null);
    }

    public static RunWire combatPauseReport(String session, String player, long combatId, long actionId, long choiceId, String owner) {
        return new RunWire(COMBAT_PAUSE_REPORT, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, combatId, actionId, choiceId, WireMessage.identifier(owner), false, 0, null, null);
    }

    public static RunWire combatCompleteReport(String session, String player, long combatId, long actionId, boolean combatOver) {
        return new RunWire(COMBAT_COMPLETE_REPORT, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, combatId, actionId, 0, null, combatOver, 0, null, null);
    }

    public static RunWire combatChecksum(String session, String player, long combatId, long seq, String hash) {
        return new RunWire(COMBAT_CHECKSUM, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, combatId, 0, 0, null, false, seq, checkedHash(hash), null);
    }

    public static RunWire combatEvent(PlayerActionQueues.Event event) {
        return new RunWire(COMBAT_EVENT, null, null, null, null, null, null, null, event,
                event.combat, event.action, event.choice, event.choiceOwner, false, event.sequence, null, null);
    }

    public static RunWire combatCommitted(String session, long combatId, long seq, String hash) {
        return new RunWire(COMBAT_COMMITTED, WireMessage.identifier(session), "relay",
                null, null, null, null, null, null, combatId, 0, 0, null, false, seq, checkedHash(hash), null);
    }

    public static RunWire combatResultReport(String session, String player, RunEvent resultEvent) {
        if (resultEvent == null || resultEvent.kind != RunEvent.Kind.COMBAT_RESULT) {
            throw new IllegalArgumentException("Expected COMBAT_RESULT event");
        }
        return new RunWire(COMBAT_RESULT_REPORT, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, resultEvent, null, null, null, resultEvent.longArg, 0, 0, null, resultEvent.boolArg, 0, resultEvent.textArg, null);
    }

    public static RunWire error(String code) {
        return new RunWire(ERROR, null, null, null, null, null, null, null, null,
                0, 0, 0, null, false, 0, null, WireMessage.identifier(code));
    }

    public static RunWire catchupBegin(String session, String player) {
        return new RunWire(CATCHUP_BEGIN, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, 0, 0, 0, null, false, 0, null, null);
    }

    public static RunWire catchupEnd(String session, String player) {
        return new RunWire(CATCHUP_END, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, 0, 0, 0, null, false, 0, null, null);
    }

    public static RunWire saveSnapshot(String session, byte[] saveBytes) {
        if (saveBytes == null || saveBytes.length < 16 || saveBytes.length > MAX_FRAME - 128) {
            throw new IllegalArgumentException("Invalid save snapshot length");
        }
        return new RunWire(SAVE_SNAPSHOT, WireMessage.identifier(session), "relay",
                null, null, null, null, null, null, 0, 0, 0, null, false, 0, null, null, saveBytes);
    }

    public static RunWire syncPlayerData(String session, String player, long epoch, byte[] snapshotBytes) {
        if (epoch < 0 || snapshotBytes == null || snapshotBytes.length < 16 || snapshotBytes.length > MAX_FRAME - 256) {
            throw new IllegalArgumentException("Invalid SYNC_PLAYER_DATA payload");
        }
        return new RunWire(SYNC_PLAYER_DATA, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, 0, 0, 0, null, false, epoch, null, null, snapshotBytes);
    }

    public static RunWire syncRng(String session, String sender, long epoch, byte[] rngBytes) {
        if (epoch < 1 || rngBytes == null || rngBytes.length < 16 || rngBytes.length > 4096) {
            throw new IllegalArgumentException("Invalid SYNC_RNG payload");
        }
        return new RunWire(SYNC_RNG, WireMessage.identifier(session), WireMessage.identifier(sender),
                null, null, null, null, null, null, 0, 0, 0, null, false, epoch, null, null, rngBytes);
    }

    public static RunWire nativeMapVote(String session, String player, int act, int floor, int x, int y, boolean isBoss) {
        return new RunWire(NATIVE_MAP_VOTE, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, act, floor, x, Integer.toString(y), isBoss, 0, null, null, null);
    }

    public static RunWire nativeMapCommit(String session, int act, int floor, int x, int y, boolean isBoss) {
        return new RunWire(NATIVE_MAP_COMMIT, WireMessage.identifier(session), "relay",
                null, null, null, null, null, null, act, floor, x, Integer.toString(y), isBoss, 0, null, null, null);
    }

    public static RunWire nativeRoomReady(String session, String player, long roomSeq, boolean ready) {
        if (roomSeq < 0) { throw new IllegalArgumentException("Invalid roomSeq"); }
        return new RunWire(NATIVE_ROOM_READY, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, null, 0, 0, 0, null, ready, roomSeq, null, null, null);
    }

    public int mapAct() { return (int) combatId; }
    public int mapFloor() { return (int) actionId; }
    public int mapX() { return (int) choiceId; }
    public int mapY() { return choiceOwner == null || choiceOwner.isEmpty() ? -1 : Integer.parseInt(choiceOwner); }

    private static String checkedHash(String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid SHA-256 hash");
        }
        return hash;
    }

    private static void writeRunEvent(DataOutputStream out, RunEvent e) throws IOException {
        out.writeLong(e.sequence);
        out.writeUTF(e.kind.name());
        out.writeUTF(e.playerId);
        out.writeUTF(e.textArg);
        out.writeUTF(e.textArg2);
        out.writeLong(e.longArg);
        out.writeInt(e.intArg);
        out.writeBoolean(e.boolArg);
        out.writeInt(e.playerHp.size());
        for (Map.Entry<String, Integer> entry : e.playerHp.entrySet()) {
            out.writeUTF(entry.getKey());
            out.writeInt(entry.getValue());
        }
        out.writeInt(e.playerPotions.size());
        for (Map.Entry<String, List<String>> entry : e.playerPotions.entrySet()) {
            out.writeUTF(entry.getKey());
            out.writeInt(entry.getValue().size());
            for (String p : entry.getValue()) { out.writeUTF(p); }
        }
        out.writeInt(e.playerMaxHp.size());
        for (Map.Entry<String, Integer> entry : e.playerMaxHp.entrySet()) {
            out.writeUTF(entry.getKey());
            out.writeInt(entry.getValue());
        }
        out.writeInt(e.playerGold.size());
        for (Map.Entry<String, Integer> entry : e.playerGold.entrySet()) {
            out.writeUTF(entry.getKey());
            out.writeInt(entry.getValue());
        }
        out.writeInt(e.playerDeckSnapshots.size());
        for (Map.Entry<String, List<String>> entry : e.playerDeckSnapshots.entrySet()) {
            out.writeUTF(entry.getKey());
            out.writeInt(entry.getValue().size());
            for (String d : entry.getValue()) { out.writeUTF(d); }
        }
    }

    private static RunEvent readRunEvent(DataInputStream in) throws IOException {
        long seq = in.readLong();
        RunEvent.Kind kind = RunEvent.Kind.valueOf(in.readUTF());
        String pid = in.readUTF();
        String t1 = in.readUTF();
        String t2 = in.readUTF();
        long lArg = in.readLong();
        int iArg = in.readInt();
        boolean bArg = in.readBoolean();
        int hpCount = in.readInt();
        if (hpCount < 0 || hpCount > 4) { throw new IOException("Invalid hp map size"); }
        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < hpCount; i++) { hp.put(in.readUTF(), in.readInt()); }
        int potCount = in.readInt();
        if (potCount < 0 || potCount > 4) { throw new IOException("Invalid potion map size"); }
        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
        for (int i = 0; i < potCount; i++) {
            String owner = in.readUTF();
            int slots = in.readInt();
            if (slots < 0 || slots > 10) { throw new IOException("Invalid potion slots"); }
            List<String> list = new ArrayList<String>();
            for (int j = 0; j < slots; j++) { list.add(in.readUTF()); }
            pots.put(owner, list);
        }
        int maxHpCount = in.readInt();
        if (maxHpCount < 0 || maxHpCount > 4) { throw new IOException("Invalid maxHp map size"); }
        Map<String, Integer> maxHp = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < maxHpCount; i++) { maxHp.put(in.readUTF(), in.readInt()); }
        int goldCount = in.readInt();
        if (goldCount < 0 || goldCount > 4) { throw new IOException("Invalid gold map size"); }
        Map<String, Integer> gold = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < goldCount; i++) { gold.put(in.readUTF(), in.readInt()); }
        int deckCount = in.readInt();
        if (deckCount < 0 || deckCount > 4) { throw new IOException("Invalid deck map size"); }
        Map<String, List<String>> decks = new LinkedHashMap<String, List<String>>();
        for (int i = 0; i < deckCount; i++) {
            String owner = in.readUTF();
            int cards = in.readInt();
            if (cards < 0 || cards > 250) { throw new IOException("Invalid masterDeck size"); }
            List<String> list = new ArrayList<String>();
            for (int j = 0; j < cards; j++) { list.add(in.readUTF()); }
            decks.put(owner, list);
        }
        switch (kind) {
            case SELECT_CHARACTER: return RunEvent.selectCharacter(seq, pid, t1);
            case LOBBY_READY: return RunEvent.lobbyReady(seq, pid, bArg);
            case START_RUN: return RunEvent.startRun(seq, lArg);
            case MAP_VOTE: return RunEvent.mapVote(seq, pid, t1);
            case MAP_TRAVEL: return RunEvent.mapTravel(seq, t1);
            case COMBAT_RESULT: return RunEvent.combatResult(seq, lArg, bArg, t1, hp, pots, maxHp, gold, decks);
            case CLAIM_GOLD: return RunEvent.claimGold(seq, pid);
            case CLAIM_CARD: return RunEvent.claimCard(seq, pid, iArg);
            case CLAIM_POTION: return RunEvent.claimPotion(seq, pid, bArg);
            case CLAIM_RELIC_REWARD: return RunEvent.claimRelicReward(seq, pid, bArg);
            case CLAIM_BOSS_RELIC: return RunEvent.claimBossRelic(seq, pid, iArg);
            case REST_ACTION: return RunEvent.restAction(seq, pid, t1, t2);
            case SHOP_BUY: return RunEvent.shopBuy(seq, pid, iArg);
            case SHOP_REMOVE: return RunEvent.shopRemove(seq, pid, t1);
            case CLAIM_TREASURE: return RunEvent.claimTreasure(seq, pid);
            case CLAIM_SAPPHIRE_KEY: return RunEvent.claimSapphireKey(seq, pid);
            case EVENT_CHOOSE: return RunEvent.eventChoose(seq, pid, iArg, t1);
            case LEAVE_ROOM: return RunEvent.leaveRoom(seq, pid);
            default: throw new IOException("Unsupported RunEvent kind: " + kind);
        }
    }

    public static void write(OutputStream stream, RunWire msg) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream body = new DataOutputStream(buffer);
        body.writeInt(MAGIC);
        body.writeByte(msg.kind);
        switch (msg.kind) {
            case HELLO:
                BinaryCodec.write(body, WireMessage.hello(msg.sessionId, msg.playerId, msg.token, msg.handshake));
                break;
            case READY:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                break;
            case RUN_PROPOSE:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                writeRunEvent(body, msg.runEvent);
                break;
            case RUN_EVENT:
                writeRunEvent(body, msg.runEvent);
                break;
            case RUN_CHECKSUM:
            case RUN_COMMITTED:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.sequence);
                body.writeUTF(msg.hash);
                break;
            case COMBAT_COMMAND:
                BinaryCodec.write(body, WireMessage.command(msg.command));
                break;
            case COMBAT_CHOICE:
                BinaryCodec.write(body, WireMessage.choice(WireMessage.CHOICE, msg.choice));
                break;
            case COMBAT_PAUSE_REPORT:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.combatId);
                body.writeLong(msg.actionId);
                body.writeLong(msg.choiceId);
                body.writeUTF(msg.choiceOwner);
                break;
            case COMBAT_COMPLETE_REPORT:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.combatId);
                body.writeLong(msg.actionId);
                body.writeBoolean(msg.flag);
                break;
            case COMBAT_CHECKSUM:
            case COMBAT_COMMITTED:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.combatId);
                body.writeLong(msg.sequence);
                body.writeUTF(msg.hash);
                break;
            case COMBAT_EVENT:
                SchedulerCodec.write(body, msg.combatEvent);
                break;
            case COMBAT_RESULT_REPORT:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                writeRunEvent(body, msg.runEvent);
                break;
            case ERROR:
                body.writeUTF(msg.error);
                break;
            case CATCHUP_BEGIN:
            case CATCHUP_END:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                break;
            case SAVE_SNAPSHOT:
                body.writeUTF(msg.sessionId);
                body.writeInt(msg.rawBytes.length);
                body.write(msg.rawBytes);
                break;
            case SYNC_PLAYER_DATA:
            case SYNC_RNG:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.sequence);
                body.writeInt(msg.rawBytes.length);
                body.write(msg.rawBytes);
                break;
            case NATIVE_MAP_VOTE:
            case NATIVE_MAP_COMMIT:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeInt(msg.mapAct());
                body.writeInt(msg.mapFloor());
                body.writeInt(msg.mapX());
                body.writeInt(msg.mapY());
                body.writeBoolean(msg.flag);
                break;
            case NATIVE_ROOM_READY:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.sequence);
                body.writeBoolean(msg.flag);
                break;
            default:
                throw new IOException("Unknown RunWire kind: " + msg.kind);
        }
        body.flush();
        byte[] bytes = buffer.toByteArray();
        if (bytes.length > MAX_FRAME) { throw new IOException("RunWire frame too large"); }
        synchronized (stream) {
            DataOutputStream out = new DataOutputStream(stream);
            out.writeInt(bytes.length);
            out.write(bytes);
            out.flush();
        }
    }

    public static void writeSocket(final Socket socket, RunWire msg) throws IOException {
        TimerTask guard = new TimerTask() {
            @Override public void run() { try { socket.close(); } catch (IOException ignored) { } }
        };
        TIMEOUTS.schedule(guard, WRITE_TIMEOUT_MS);
        try { write(socket.getOutputStream(), msg); }
        finally { guard.cancel(); }
    }

    public static RunWire read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        int length = in.readInt();
        if (length < 5 || length > MAX_FRAME) { throw new IOException("Invalid RunWire frame length: " + length); }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        DataInputStream body = new DataInputStream(new ByteArrayInputStream(bytes));
        if (body.readInt() != MAGIC) { throw new IOException("Wrong RunWire protocol"); }
        int kind = body.readUnsignedByte();
        try {
            RunWire result;
            switch (kind) {
                case HELLO: {
                    WireMessage w = BinaryCodec.read(body);
                    if (w.getKind() != WireMessage.HELLO) { throw new IOException("Expected HELLO"); }
                    result = hello(w.getSessionId(), w.getPlayerId(), w.getToken(), w.getHandshake());
                    break;
                }
                case READY:
                    result = ready(body.readUTF(), body.readUTF());
                    break;
                case RUN_PROPOSE:
                    result = runPropose(body.readUTF(), body.readUTF(), readRunEvent(body));
                    break;
                case RUN_EVENT:
                    result = runEvent(readRunEvent(body));
                    break;
                case RUN_CHECKSUM:
                    result = runChecksum(body.readUTF(), body.readUTF(), body.readLong(), body.readUTF());
                    break;
                case RUN_COMMITTED: {
                    String s = body.readUTF();
                    String p = body.readUTF();
                    if (!"relay".equals(p)) { throw new IOException("Invalid run committed sender"); }
                    result = runCommitted(s, body.readLong(), body.readUTF());
                    break;
                }
                case COMBAT_COMMAND: {
                    WireMessage w = BinaryCodec.read(body);
                    if (w.getKind() != WireMessage.COMMAND) { throw new IOException("Expected COMMAND"); }
                    result = combatCommand(w.getCommand());
                    break;
                }
                case COMBAT_CHOICE: {
                    WireMessage w = BinaryCodec.read(body);
                    if (w.getKind() != WireMessage.CHOICE) { throw new IOException("Expected CHOICE"); }
                    result = combatChoice(w.getChoice());
                    break;
                }
                case COMBAT_PAUSE_REPORT:
                    result = combatPauseReport(body.readUTF(), body.readUTF(), body.readLong(), body.readLong(), body.readLong(), body.readUTF());
                    break;
                case COMBAT_COMPLETE_REPORT:
                    result = combatCompleteReport(body.readUTF(), body.readUTF(), body.readLong(), body.readLong(), body.readBoolean());
                    break;
                case COMBAT_CHECKSUM:
                    result = combatChecksum(body.readUTF(), body.readUTF(), body.readLong(), body.readLong(), body.readUTF());
                    break;
                case COMBAT_COMMITTED: {
                    String s = body.readUTF();
                    String p = body.readUTF();
                    if (!"relay".equals(p)) { throw new IOException("Invalid combat committed sender"); }
                    result = combatCommitted(s, body.readLong(), body.readLong(), body.readUTF());
                    break;
                }
                case COMBAT_EVENT:
                    result = combatEvent(SchedulerCodec.read(body));
                    break;
                case COMBAT_RESULT_REPORT:
                    result = combatResultReport(body.readUTF(), body.readUTF(), readRunEvent(body));
                    break;
                case ERROR:
                    result = error(body.readUTF());
                    break;
                case CATCHUP_BEGIN:
                    result = catchupBegin(body.readUTF(), body.readUTF());
                    break;
                case CATCHUP_END:
                    result = catchupEnd(body.readUTF(), body.readUTF());
                    break;
                case SAVE_SNAPSHOT: {
                    String s = body.readUTF();
                    int len = body.readInt();
                    if (len < 16 || len > MAX_FRAME - 128) { throw new IOException("Invalid SAVE_SNAPSHOT length"); }
                    byte[] raw = new byte[len];
                    body.readFully(raw);
                    result = saveSnapshot(s, raw);
                    break;
                }
                case SYNC_PLAYER_DATA: {
                    String s = body.readUTF();
                    String p = body.readUTF();
                    long epoch = body.readLong();
                    int len = body.readInt();
                    if (len < 16 || len > MAX_FRAME - 256) { throw new IOException("Invalid SYNC_PLAYER_DATA length"); }
                    byte[] raw = new byte[len];
                    body.readFully(raw);
                    result = syncPlayerData(s, p, epoch, raw);
                    break;
                }
                case SYNC_RNG: {
                    String s = body.readUTF();
                    String p = body.readUTF();
                    long epoch = body.readLong();
                    int len = body.readInt();
                    if (len < 16 || len > 4096) { throw new IOException("Invalid SYNC_RNG length"); }
                    byte[] raw = new byte[len];
                    body.readFully(raw);
                    result = syncRng(s, p, epoch, raw);
                    break;
                }
                case NATIVE_MAP_VOTE:
                    result = nativeMapVote(body.readUTF(), body.readUTF(), body.readInt(), body.readInt(),
                            body.readInt(), body.readInt(), body.readBoolean());
                    break;
                case NATIVE_MAP_COMMIT: {
                    String s = body.readUTF();
                    String p = body.readUTF();
                    if (!"relay".equals(p)) { throw new IOException("Invalid NATIVE_MAP_COMMIT sender"); }
                    result = nativeMapCommit(s, body.readInt(), body.readInt(),
                            body.readInt(), body.readInt(), body.readBoolean());
                    break;
                }
                case NATIVE_ROOM_READY:
                    result = nativeRoomReady(body.readUTF(), body.readUTF(), body.readLong(), body.readBoolean());
                    break;
                default:
                    throw new IOException("Unknown RunWire kind: " + kind);
            }
            if (body.available() != 0) { throw new IOException("Trailing RunWire bytes"); }
            return result;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid RunWire payload", invalid);
        }
    }
}
