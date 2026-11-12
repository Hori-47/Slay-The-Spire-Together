package io.spirecoop.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * One player intent, before the host assigns a global order.
 * The transport must bind playerId to the connection; a claimed ID is not authentication.
 */
public final class Command {
    public static final int MAX_PAYLOAD_BYTES = 65536;
    public static final int MAX_ID_BYTES = 128;

    private final String sessionId;
    private final String playerId;
    private final long clientSequence;
    private final String type;
    private final byte[] payload;

    public Command(String sessionId, String playerId, long clientSequence,
                   String type, byte[] payload) {
        this.sessionId = checkedIdentifier(sessionId, "sessionId");
        this.playerId = checkedIdentifier(playerId, "playerId");
        this.type = checkedIdentifier(type, "type");
        if (clientSequence < 1) {
            throw new IllegalArgumentException("clientSequence must start at 1");
        }
        if (payload == null || payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("payload must contain 0..65536 bytes");
        }
        this.clientSequence = clientSequence;
        this.payload = payload.clone();
    }

    static String checkedIdentifier(String value, String name) {
        if (value == null || value.isEmpty()
                || value.getBytes(StandardCharsets.UTF_8).length > MAX_ID_BYTES) {
            throw new IllegalArgumentException(name + " must contain 1..128 UTF-8 bytes");
        }
        // Do not permit replacement encoding, control characters or whitespace-only IDs.
        if (!new String(value.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).equals(value)
                || value.trim().isEmpty()) {
            throw new IllegalArgumentException(name + " must be a valid identifier");
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                throw new IllegalArgumentException(name + " contains a control character");
            }
        }
        return value;
    }

    public String getSessionId() { return sessionId; }
    public String getPlayerId() { return playerId; }
    public long getClientSequence() { return clientSequence; }
    public String getType() { return type; }
    public byte[] getPayload() { return payload.clone(); }

    /** Stable, length-prefixed UTF-8/big-endian representation, independent of locale. */
    public byte[] canonicalBytes() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(1); // Canonical encoding version, not a game version.
            writeString(out, sessionId);
            writeString(out, playerId);
            out.writeLong(clientSequence);
            writeString(out, type);
            out.writeInt(payload.length);
            out.write(payload);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException("In-memory encoding failed", impossible);
        }
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(encoded.length);
        out.write(encoded);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) { return true; }
        if (!(other instanceof Command)) { return false; }
        Command that = (Command) other;
        return clientSequence == that.clientSequence
                && sessionId.equals(that.sessionId) && playerId.equals(that.playerId)
                && type.equals(that.type) && Arrays.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        int result = sessionId.hashCode();
        result = 31 * result + playerId.hashCode();
        result = 31 * result + (int) (clientSequence ^ (clientSequence >>> 32));
        result = 31 * result + type.hashCode();
        return 31 * result + Arrays.hashCode(payload);
    }
}
