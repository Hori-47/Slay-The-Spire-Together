package io.spirecoop.core;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Serializes received intents, with exact retry deduplication for the whole session.
 * This does not decide card legality. The adapter owns validation of new intents, and
 * must preserve retries: do not reject an already accepted retry against a later game state.
 */
public final class HostSequencer {
    public static final int DEFAULT_MAX_COMMANDS = 100000;

    private final String sessionId;
    private final int maxCommands;
    private final Map<String, Map<Long, OrderedCommand>> history = new HashMap<String, Map<Long, OrderedCommand>>();
    private long lastSequence;

    public HostSequencer(String sessionId, Collection<String> playerIds) {
        this(sessionId, playerIds, DEFAULT_MAX_COMMANDS);
    }

    public HostSequencer(String sessionId, Collection<String> playerIds, int maxCommands) {
        this.sessionId = Command.checkedIdentifier(sessionId, "sessionId");
        if (playerIds == null || playerIds.isEmpty() || maxCommands < 1) {
            throw new IllegalArgumentException("A roster and a positive history limit are required");
        }
        this.maxCommands = maxCommands;
        for (String player : playerIds) {
            Command.checkedIdentifier(player, "playerId");
            if (history.put(player, new HashMap<Long, OrderedCommand>()) != null) {
                throw new IllegalArgumentException("Duplicate playerId: " + player);
            }
        }
    }

    public synchronized OrderedCommand accept(Command command) {
        if (command == null || !sessionId.equals(command.getSessionId())) {
            throw new ProtocolException("Wrong session");
        }
        Map<Long, OrderedCommand> playerHistory = history.get(command.getPlayerId());
        if (playerHistory == null) {
            throw new ProtocolException("Player is not in the session roster");
        }
        OrderedCommand previous = playerHistory.get(command.getClientSequence());
        if (previous != null) {
            if (!previous.getCommand().equals(command)) {
                throw new ProtocolException("Conflicting retry for player sequence " + command.getClientSequence());
            }
            return previous;
        }
        long expected = (long) playerHistory.size() + 1;
        if (command.getClientSequence() != expected) {
            throw new ProtocolException("Expected player sequence " + expected + ", received " + command.getClientSequence());
        }
        if (lastSequence >= maxCommands) {
            // Never silently evict history: that would make old retries ambiguous.
            throw new ProtocolException("Session command history limit reached");
        }
        OrderedCommand accepted = new OrderedCommand(lastSequence + 1, command);
        playerHistory.put(command.getClientSequence(), accepted);
        lastSequence++;
        return accepted;
    }

    public synchronized long lastSequence() { return lastSequence; }
}
