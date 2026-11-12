package io.spirecoop.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Deterministic ordered execution, deliberately fail-closed on gaps or simulation failures.
 * Own the supplied state exclusively; do not mutate it outside this executor.
 */
public final class Replica {
    private final String sessionId;
    private final CanonicalState state;
    private final int maxCommands;
    private final Map<Long, Applied> history = new HashMap<Long, Applied>();
    private final Map<String, Long> playerSequences = new HashMap<String, Long>();
    private long lastSequence;
    private String stateHash;
    private boolean failed;
    private boolean applying;

    public Replica(String sessionId, CanonicalState state) {
        this(sessionId, state, HostSequencer.DEFAULT_MAX_COMMANDS);
    }

    public Replica(String sessionId, CanonicalState state, int maxCommands) {
        this.sessionId = Command.checkedIdentifier(sessionId, "sessionId");
        if (state == null || maxCommands < 1) {
            throw new IllegalArgumentException("A state and a positive history limit are required");
        }
        this.state = state;
        this.maxCommands = maxCommands;
        this.stateHash = Checksums.sha256(state);
    }

    public synchronized ApplyResult apply(OrderedCommand envelope) {
        requireHealthy();
        if (applying) { throw new ProtocolException("Reentrant simulation execution is forbidden"); }
        if (envelope == null || !sessionId.equals(envelope.getCommand().getSessionId())) {
            throw new ProtocolException("Wrong session");
        }
        long sequence = envelope.getGlobalSequence();
        Applied previous = history.get(sequence);
        if (previous != null) {
            if (!previous.envelope.equals(envelope)) {
                throw new ProtocolException("Conflicting global sequence " + sequence);
            }
            // Return the digest at that historical boundary, not the current digest.
            return new ApplyResult(false, sequence, previous.hash);
        }
        if (sequence != lastSequence + 1) {
            throw new ProtocolException("Expected global sequence " + (lastSequence + 1) + ", received " + sequence);
        }
        Command command = envelope.getCommand();
        Long playerLast = playerSequences.get(command.getPlayerId());
        long expectedPlayer = playerLast == null ? 1 : playerLast + 1;
        if (command.getClientSequence() != expectedPlayer) {
            throw new ProtocolException("Invalid player sequence inside ordered stream");
        }
        if (history.size() >= maxCommands) {
            throw new ProtocolException("Replica command history limit reached");
        }
        applying = true;
        String nextHash;
        try {
            state.apply(command);
            nextHash = Checksums.sha256(state);
        } catch (RuntimeException failure) {
            // An adapter may already have partially mutated. Retrying would be unsafe.
            failed = true;
            throw new ProtocolException("Simulation failed; discard this replica and recover from a verified boundary", failure);
        } catch (Error failure) {
            failed = true;
            throw failure;
        } finally {
            applying = false;
        }
        history.put(sequence, new Applied(envelope, nextHash));
        playerSequences.put(command.getPlayerId(), command.getClientSequence());
        lastSequence = sequence;
        stateHash = nextHash;
        return new ApplyResult(true, sequence, nextHash);
    }

    public synchronized long lastSequence() { return lastSequence; }

    public synchronized String stateHash() {
        requireHealthy();
        return stateHash;
    }

    public synchronized boolean isFailed() { return failed; }

    private void requireHealthy() {
        if (failed) { throw new ProtocolException("Replica is failed; recovery is required"); }
    }

    private static final class Applied {
        private final OrderedCommand envelope;
        private final String hash;
        private Applied(OrderedCommand envelope, String hash) {
            this.envelope = envelope;
            this.hash = hash;
        }
    }

    public static final class ApplyResult {
        private final boolean isNew;
        private final long sequence;
        private final String stateHash;
        private ApplyResult(boolean isNew, long sequence, String stateHash) {
            this.isNew = isNew;
            this.sequence = sequence;
            this.stateHash = stateHash;
        }
        public boolean isNew() { return isNew; }
        public long getSequence() { return sequence; }
        public String getStateHash() { return stateHash; }
    }
}
