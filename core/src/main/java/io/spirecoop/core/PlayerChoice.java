package io.spirecoop.core;

import java.util.Arrays;

/**
 * A host-confirmed choice for one paused action. Construction does NOT authenticate
 * the sender: the transport/host must authorize the player before submitting it.
 */
public final class PlayerChoice {
    private final String sessionId;
    private final String playerId;
    private final long actionSequence;
    private final long choiceId;
    private final byte[] payload;

    public PlayerChoice(String sessionId, String playerId, long actionSequence,
                        long choiceId, byte[] payload) {
        this.sessionId = Command.checkedIdentifier(sessionId, "sessionId");
        this.playerId = Command.checkedIdentifier(playerId, "playerId");
        if (actionSequence < 1 || choiceId < 1 || payload == null
                || payload.length > Command.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Positive action/choice IDs and a bounded payload are required");
        }
        this.actionSequence = actionSequence;
        this.choiceId = choiceId;
        this.payload = payload.clone();
    }

    public String getSessionId() { return sessionId; }
    public String getPlayerId() { return playerId; }
    public long getActionSequence() { return actionSequence; }
    public long getChoiceId() { return choiceId; }
    public byte[] getPayload() { return payload.clone(); }

    @Override
    public boolean equals(Object other) {
        if (this == other) { return true; }
        if (!(other instanceof PlayerChoice)) { return false; }
        PlayerChoice that = (PlayerChoice) other;
        return actionSequence == that.actionSequence && choiceId == that.choiceId
                && sessionId.equals(that.sessionId) && playerId.equals(that.playerId)
                && Arrays.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        int result = sessionId.hashCode();
        result = 31 * result + playerId.hashCode();
        result = 31 * result + (int) (actionSequence ^ (actionSequence >>> 32));
        result = 31 * result + (int) (choiceId ^ (choiceId >>> 32));
        return 31 * result + Arrays.hashCode(payload);
    }
}
