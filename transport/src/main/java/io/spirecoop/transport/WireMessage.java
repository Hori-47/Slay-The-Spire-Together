package io.spirecoop.transport;

import io.spirecoop.core.Command;
import io.spirecoop.core.Handshake;
import io.spirecoop.core.OrderedCommand;
import io.spirecoop.core.PlayerChoice;
import java.nio.charset.StandardCharsets;

/** Diagnostic protocol messages. No Java object deserialization is used. */
public final class WireMessage {
    public static final int HELLO = 1, READY = 2, COMMAND = 3, ORDERED = 4, CHECKSUM = 5, ERROR = 6;
    public static final int CHOICE = 7, CONFIRMED_CHOICE = 8, CHOICE_WAIT = 9;
    private PlayerChoice choice;
    private final int kind;
    private String sessionId, playerId, token, hash, error;
    private Handshake handshake;
    private Command command;
    private OrderedCommand ordered;
    private long sequence;

    private WireMessage(int kind) { this.kind = kind; }
    public static WireMessage choice(int kind, PlayerChoice choice) {
        if (choice == null || (kind != CHOICE && kind != CONFIRMED_CHOICE && kind != CHOICE_WAIT)) {
            throw new IllegalArgumentException("Invalid choice message");
        }
        WireMessage result = new WireMessage(kind); result.choice = choice; return result;
    }
    public PlayerChoice getChoice() { return choice; }

    public static WireMessage hello(String session, String player, String token, Handshake handshake) {
        WireMessage result = identity(HELLO, session, player);
        result.token = identifier(token);
        if (handshake == null) { throw new IllegalArgumentException("Missing handshake"); }
        result.handshake = handshake;
        return result;
    }
    public static WireMessage ready(String session, String player) {
        return identity(READY, session, player);
    }
    public static WireMessage command(Command command) {
        if (command == null) { throw new IllegalArgumentException("Missing command"); }
        WireMessage result = new WireMessage(COMMAND);
        result.command = command;
        return result;
    }
    public static WireMessage ordered(OrderedCommand ordered) {
        if (ordered == null) { throw new IllegalArgumentException("Missing ordered command"); }
        WireMessage result = new WireMessage(ORDERED);
        result.ordered = ordered;
        return result;
    }
    public static WireMessage checksum(String session, String player, long sequence, String hash) {
        WireMessage result = identity(CHECKSUM, session, player);
        if (sequence < 1 || hash == null || !hash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid checksum boundary or SHA-256 digest");
        }
        result.sequence = sequence;
        result.hash = hash;
        return result;
    }
    public static WireMessage error(String code) {
        WireMessage result = new WireMessage(ERROR);
        result.error = identifier(code);
        return result;
    }
    private static WireMessage identity(int kind, String session, String player) {
        WireMessage result = new WireMessage(kind);
        result.sessionId = identifier(session);
        result.playerId = identifier(player);
        return result;
    }
    static String identifier(String value) {
        if (value == null || value.trim().isEmpty()
                || value.getBytes(StandardCharsets.UTF_8).length > Command.MAX_ID_BYTES
                || !new String(value.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).equals(value)) {
            throw new IllegalArgumentException("Invalid identifier");
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) { throw new IllegalArgumentException("Control character in identifier"); }
        }
        return value;
    }
    public int getKind() { return kind; }
    public String getSessionId() { return sessionId; }
    public String getPlayerId() { return playerId; }
    public String getToken() { return token; }
    public Handshake getHandshake() { return handshake; }
    public Command getCommand() { return command; }
    public OrderedCommand getOrdered() { return ordered; }
    public long getSequence() { return sequence; }
    public String getHash() { return hash; }
    public String getError() { return error; }
}
