package io.spirecoop.transport;

import io.spirecoop.core.Command;
import io.spirecoop.core.Handshake;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Versioned framed protocol for host-confirmed multi-queue lifecycle coordination.
 * Separate from legacy CombatRelay frames; never uses Java object deserialization.
 */
public final class SchedulerWire {
    public static final int HELLO = 1;
    public static final int READY = 2;
    public static final int COMMAND = 3;
    public static final int CHOICE = 4;
    public static final int PAUSE_REPORT = 5;
    public static final int COMPLETE_REPORT = 6;
    public static final int CHECKSUM = 7;
    public static final int EVENT = 8;
    public static final int COMMITTED = 9;
    public static final int ERROR = 10;

    public static final int PROTOCOL_VERSION = 2;
    public static final String MOD_VERSION = "scheduler-v1";

    private static final int MAGIC = 0x53515231;
    private static final int MAX_FRAME = 128 * 1024;
    private static final long WRITE_TIMEOUT_MS = 2000L;
    private static final Timer TIMEOUTS = new Timer("spirecoop-scheduler-write-timeout", true);

    public final int kind;
    public final String sessionId;
    public final String playerId;
    public final String token;
    public final Handshake handshake;
    public final Command command;
    public final PlayerChoice choice;
    public final PlayerActionQueues.Event event;
    public final long actionId;
    public final long choiceId;
    public final String choiceOwner;
    public final boolean combatOver;
    public final long sequence;
    public final String hash;
    public final String error;

    private SchedulerWire(int kind, String sessionId, String playerId, String token, Handshake handshake,
                          Command command, PlayerChoice choice, PlayerActionQueues.Event event,
                          long actionId, long choiceId, String choiceOwner, boolean combatOver,
                          long sequence, String hash, String error) {
        this.kind = kind;
        this.sessionId = sessionId;
        this.playerId = playerId;
        this.token = token;
        this.handshake = handshake;
        this.command = command;
        this.choice = choice;
        this.event = event;
        this.actionId = actionId;
        this.choiceId = choiceId;
        this.choiceOwner = choiceOwner;
        this.combatOver = combatOver;
        this.sequence = sequence;
        this.hash = hash;
        this.error = error;
    }

    public static SchedulerWire hello(String session, String player, String token, Handshake handshake) {
        if (handshake == null) { throw new IllegalArgumentException("Missing handshake"); }
        return new SchedulerWire(HELLO, WireMessage.identifier(session), WireMessage.identifier(player),
                WireMessage.identifier(token), handshake, null, null, null, 0, 0, null, false, 0, null, null);
    }

    public static SchedulerWire ready(String session, String player) {
        return new SchedulerWire(READY, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, 0, 0, null, false, 0, null, null);
    }

    public static SchedulerWire command(Command command) {
        if (command == null) { throw new IllegalArgumentException("Missing command"); }
        return new SchedulerWire(COMMAND, command.getSessionId(), command.getPlayerId(),
                null, null, command, null, null, 0, 0, null, false, 0, null, null);
    }

    public static SchedulerWire choice(PlayerChoice choice) {
        if (choice == null) { throw new IllegalArgumentException("Missing choice"); }
        return new SchedulerWire(CHOICE, choice.getSessionId(), choice.getPlayerId(),
                null, null, null, choice, null, choice.getActionSequence(), choice.getChoiceId(),
                choice.getPlayerId(), false, 0, null, null);
    }

    public static SchedulerWire pauseReport(String session, String player, long actionId, long choiceId, String choiceOwner) {
        if (actionId < 1 || choiceId < 1) { throw new IllegalArgumentException("Invalid pause report IDs"); }
        return new SchedulerWire(PAUSE_REPORT, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, actionId, choiceId, WireMessage.identifier(choiceOwner), false, 0, null, null);
    }

    public static SchedulerWire completeReport(String session, String player, long actionId, boolean combatOver) {
        if (actionId < 1) { throw new IllegalArgumentException("Invalid complete report actionId"); }
        return new SchedulerWire(COMPLETE_REPORT, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, actionId, 0, null, combatOver, 0, null, null);
    }

    public static SchedulerWire checksum(String session, String player, long sequence, String hash) {
        if (sequence < 1 || hash == null || !hash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid checksum boundary or SHA-256 digest");
        }
        return new SchedulerWire(CHECKSUM, WireMessage.identifier(session), WireMessage.identifier(player),
                null, null, null, null, null, 0, 0, null, false, sequence, hash, null);
    }

    public static SchedulerWire event(PlayerActionQueues.Event event) {
        if (event == null) { throw new IllegalArgumentException("Missing scheduler event"); }
        return new SchedulerWire(EVENT, null, null, null, null, null, null, event,
                event.action, event.choice, event.choiceOwner, false, event.sequence, null, null);
    }

    public static SchedulerWire committed(String session, long sequence, String hash) {
        if (sequence < 1 || hash == null || !hash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid committed checksum");
        }
        return new SchedulerWire(COMMITTED, WireMessage.identifier(session), "relay",
                null, null, null, null, null, 0, 0, null, false, sequence, hash, null);
    }

    public static SchedulerWire error(String code) {
        return new SchedulerWire(ERROR, null, null, null, null, null, null, null,
                0, 0, null, false, 0, null, WireMessage.identifier(code));
    }

    public static void write(OutputStream stream, SchedulerWire msg) throws IOException {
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
            case COMMAND:
                BinaryCodec.write(body, WireMessage.command(msg.command));
                break;
            case CHOICE:
                BinaryCodec.write(body, WireMessage.choice(WireMessage.CHOICE, msg.choice));
                break;
            case PAUSE_REPORT:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.actionId);
                body.writeLong(msg.choiceId);
                body.writeUTF(msg.choiceOwner);
                break;
            case COMPLETE_REPORT:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.actionId);
                body.writeBoolean(msg.combatOver);
                break;
            case CHECKSUM:
            case COMMITTED:
                body.writeUTF(msg.sessionId);
                body.writeUTF(msg.playerId);
                body.writeLong(msg.sequence);
                body.writeUTF(msg.hash);
                break;
            case EVENT:
                SchedulerCodec.write(body, msg.event);
                break;
            case ERROR:
                body.writeUTF(msg.error);
                break;
            default:
                throw new IOException("Unknown scheduler wire kind: " + msg.kind);
        }
        body.flush();
        byte[] bytes = buffer.toByteArray();
        if (bytes.length > MAX_FRAME) {
            throw new IOException("Scheduler wire frame too large");
        }
        synchronized (stream) {
            DataOutputStream out = new DataOutputStream(stream);
            out.writeInt(bytes.length);
            out.write(bytes);
            out.flush();
        }
    }

    public static void writeSocket(final Socket socket, SchedulerWire msg) throws IOException {
        TimerTask guard = new TimerTask() {
            @Override public void run() {
                try { socket.close(); } catch (IOException ignored) { }
            }
        };
        TIMEOUTS.schedule(guard, WRITE_TIMEOUT_MS);
        try {
            write(socket.getOutputStream(), msg);
        } finally {
            guard.cancel();
        }
    }

    public static SchedulerWire read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        int length = in.readInt();
        if (length < 5 || length > MAX_FRAME) {
            throw new IOException("Invalid scheduler wire length: " + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        DataInputStream body = new DataInputStream(new ByteArrayInputStream(bytes));
        if (body.readInt() != MAGIC) {
            throw new IOException("Wrong scheduler wire protocol");
        }
        int kind = body.readUnsignedByte();
        try {
            SchedulerWire result;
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
                case COMMAND: {
                    WireMessage w = BinaryCodec.read(body);
                    if (w.getKind() != WireMessage.COMMAND) { throw new IOException("Expected COMMAND"); }
                    result = command(w.getCommand());
                    break;
                }
                case CHOICE: {
                    WireMessage w = BinaryCodec.read(body);
                    if (w.getKind() != WireMessage.CHOICE) { throw new IOException("Expected CHOICE"); }
                    result = choice(w.getChoice());
                    break;
                }
                case PAUSE_REPORT:
                    result = pauseReport(body.readUTF(), body.readUTF(), body.readLong(), body.readLong(), body.readUTF());
                    break;
                case COMPLETE_REPORT:
                    result = completeReport(body.readUTF(), body.readUTF(), body.readLong(), body.readBoolean());
                    break;
                case CHECKSUM:
                    result = checksum(body.readUTF(), body.readUTF(), body.readLong(), body.readUTF());
                    break;
                case COMMITTED: {
                    String s = body.readUTF();
                    String p = body.readUTF();
                    if (!"relay".equals(p)) { throw new IOException("Invalid committed sender"); }
                    result = committed(s, body.readLong(), body.readUTF());
                    break;
                }
                case EVENT:
                    result = event(SchedulerCodec.read(body));
                    break;
                case ERROR:
                    result = error(body.readUTF());
                    break;
                default:
                    throw new IOException("Unknown scheduler wire kind: " + kind);
            }
            if (body.available() != 0) {
                throw new IOException("Trailing scheduler wire data");
            }
            return result;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid scheduler wire payload", invalid);
        }
    }
}
