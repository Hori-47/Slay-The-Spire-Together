package io.spirecoop.core;

/**
 * Main-game-thread bridge for actions that span frames. All methods must return
 * promptly, and are called only by ActionPump.tick, never by network submission.
 * The game owns its regular frame update; poll observes its progress.
 */
public interface AsyncActionAdapter {
    /** Begin exactly one authoritative action; enqueue its original game actions here. */
    void start(OrderedCommand command);

    /** COMPLETE means all deterministic consequences, not just the visual effect, finished. */
    Progress poll();

    /**
     * Apply only this owner's selected result. On return, poll must stop reporting
     * that same choice as pending (RUNNING is valid while the game consumes it).
     * Invalid selection payloads must throw before they can silently change meaning.
     */
    void resolveChoice(PlayerChoice choice);

    /** Full stable simulation state, including RNG and queues; read only at COMPLETE. */
    byte[] canonicalBytes();

    enum Status { RUNNING, WAITING_CHOICE, COMPLETE }

    final class Progress {
        private static final Progress RUNNING = new Progress(Status.RUNNING, null, 0);
        private static final Progress COMPLETE = new Progress(Status.COMPLETE, null, 0);
        private final Status status;
        private final String ownerId;
        private final long choiceId;

        private Progress(Status status, String ownerId, long choiceId) {
            this.status = status;
            this.ownerId = ownerId;
            this.choiceId = choiceId;
        }

        public static Progress running() { return RUNNING; }
        public static Progress complete() { return COMPLETE; }
        /** Choice IDs start at 1 and increase by 1 within each action. */
        public static Progress waitingForChoice(String ownerId, long choiceId) {
            Command.checkedIdentifier(ownerId, "choice ownerId");
            if (choiceId < 1) { throw new IllegalArgumentException("choiceId must start at 1"); }
            return new Progress(Status.WAITING_CHOICE, ownerId, choiceId);
        }
        public Status getStatus() { return status; }
        public String getOwnerId() { return ownerId; }
        public long getChoiceId() { return choiceId; }
    }
}
