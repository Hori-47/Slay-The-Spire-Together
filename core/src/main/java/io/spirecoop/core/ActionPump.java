package io.spirecoop.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A serial, frame-driven executor. Accepted order and completed order are separate.
 * submit/submitChoice may run on network threads; only tick touches the game adapter.
 * Confirmed choices may arrive early and are buffered until their local waiting point.
 * This first implementation blocks subsequent actions while a choice is pending;
 * it is not the full STS2 multi-queue scheduler.
 */
public final class ActionPump {
    private final String sessionId;
    private final AsyncActionAdapter adapter;
    private final int maxCommands;
    private final int maxChoices;
    private final Map<Long, Entry> history = new HashMap<Long, Entry>();
    private final Map<String, Long> playerSequences = new HashMap<String, Long>();
    private final ArrayDeque<Entry> queue = new ArrayDeque<Entry>();
    private Entry current;
    private PendingChoice pendingChoice;
    private long acceptedSequence;
    private long completedSequence;
    private int choiceCount;
    private String lastCompletedHash;
    private Thread gameThread;
    private boolean ticking;
    private boolean failed;

    public ActionPump(String sessionId, AsyncActionAdapter adapter) {
        this(sessionId, adapter, HostSequencer.DEFAULT_MAX_COMMANDS, HostSequencer.DEFAULT_MAX_COMMANDS);
    }

    public ActionPump(String sessionId, AsyncActionAdapter adapter, int maxCommands, int maxChoices) {
        this.sessionId = Command.checkedIdentifier(sessionId, "sessionId");
        if (adapter == null || maxCommands < 1 || maxChoices < 1) {
            throw new IllegalArgumentException("An adapter and positive history limits are required");
        }
        this.adapter = adapter;
        this.maxCommands = maxCommands;
        this.maxChoices = maxChoices;
        // Deliberately no game callbacks or initial snapshot on the constructing thread.
    }

    /** Only host-confirmed commands belong here. Returns false for an exact retry. */
    public synchronized boolean submit(OrderedCommand command) {
        requireHealthy();
        if (command == null || !sessionId.equals(command.getCommand().getSessionId())) {
            throw new ProtocolException("Wrong session");
        }
        long sequence = command.getGlobalSequence();
        Entry previous = history.get(sequence);
        if (previous != null) {
            if (!previous.command.equals(command)) { throw new ProtocolException("Conflicting ordered action"); }
            return false;
        }
        if (sequence != acceptedSequence + 1) {
            throw new ProtocolException("Expected accepted sequence " + (acceptedSequence + 1));
        }
        Command intent = command.getCommand();
        Long lastPlayer = playerSequences.get(intent.getPlayerId());
        long expectedPlayer = lastPlayer == null ? 1 : lastPlayer + 1;
        if (intent.getClientSequence() != expectedPlayer) {
            throw new ProtocolException("Invalid player sequence in ordered action");
        }
        if (history.size() >= maxCommands) { throw new ProtocolException("Action history limit reached"); }
        Entry entry = new Entry(command);
        history.put(sequence, entry);
        queue.addLast(entry);
        playerSequences.put(intent.getPlayerId(), intent.getClientSequence());
        acceptedSequence = sequence;
        return true;
    }

    /**
     * Buffers an already host-confirmed result; this method does not authenticate it.
     * Early future choice IDs cannot be semantically checked until the local adapter
     * requests them. An unmatched confirmed choice at completion fails the session.
     */
    public synchronized boolean submitChoice(PlayerChoice choice) {
        requireHealthy();
        if (choice == null || !sessionId.equals(choice.getSessionId())) {
            throw new ProtocolException("Wrong choice session");
        }
        Entry entry = history.get(choice.getActionSequence());
        if (entry == null) { throw new ProtocolException("Choice refers to an unaccepted action"); }
        ChoiceEntry previous = entry.choices.get(choice.getChoiceId());
        if (previous != null) {
            if (!previous.choice.equals(choice)) { throw new ProtocolException("Conflicting confirmed choice"); }
            return false;
        }
        if (entry.completion != null) { throw new ProtocolException("Choice refers to a completed action"); }
        if (choice.getChoiceId() > maxChoices || choiceCount >= maxChoices) {
            throw new ProtocolException("Choice history limit reached");
        }
        if (pendingChoice != null && pendingChoice.actionSequence == choice.getActionSequence()
                && pendingChoice.choiceId == choice.getChoiceId()
                && !pendingChoice.ownerId.equals(choice.getPlayerId())) {
            throw new ProtocolException("Choice owner does not match the waiting point");
        }
        entry.choices.put(choice.getChoiceId(), new ChoiceEntry(choice));
        choiceCount++;
        return true;
    }

    /**
     * Call once from the game update loop. A tick starts OR polls an action, never both;
     * resolving a choice also yields until the next tick. No thread sleeps or waits here.
     */
    public synchronized void tick() {
        requireHealthy();
        if (gameThread == null) { gameThread = Thread.currentThread(); }
        if (gameThread != Thread.currentThread()) { throw new ProtocolException("tick must run on the bound game thread"); }
        if (ticking) { throw new ProtocolException("Reentrant tick is forbidden"); }
        ticking = true;
        try {
            if (current == null) {
                current = queue.pollFirst();
                if (current != null) { adapter.start(current.command); }
                return;
            }
            AsyncActionAdapter.Progress progress = adapter.poll();
            if (progress == null) { throw new ProtocolException("Adapter returned no progress"); }
            if (progress.getStatus() == AsyncActionAdapter.Status.WAITING_CHOICE) {
                handleWaiting(progress);
            } else {
                if (pendingChoice != null) { throw new ProtocolException("Adapter abandoned an unresolved choice"); }
                if (progress.getStatus() == AsyncActionAdapter.Status.COMPLETE) { completeCurrent(); }
            }
        } catch (RuntimeException failure) {
            failed = true;
            throw new ProtocolException("Async execution failed; discard pump and recover at a verified boundary", failure);
        } catch (Error failure) {
            failed = true;
            throw failure;
        } finally {
            ticking = false;
        }
    }

    private void handleWaiting(AsyncActionAdapter.Progress progress) {
        long expectedId = current.lastResolvedChoice + 1;
        if (progress.getChoiceId() != expectedId) {
            throw new ProtocolException("Adapter choice IDs must be consecutive within the action");
        }
        if (pendingChoice == null) {
            pendingChoice = new PendingChoice(current.command.getGlobalSequence(), progress.getOwnerId(), progress.getChoiceId());
        } else if (pendingChoice.choiceId != progress.getChoiceId()
                || !pendingChoice.ownerId.equals(progress.getOwnerId())) {
            throw new ProtocolException("Adapter changed the unresolved choice identity");
        }
        ChoiceEntry received = current.choices.get(progress.getChoiceId());
        if (received == null) { return; }
        if (received.resolved || !pendingChoice.ownerId.equals(received.choice.getPlayerId())) {
            throw new ProtocolException("Confirmed choice does not match the adapter owner/action/choice");
        }
        adapter.resolveChoice(received.choice);
        received.resolved = true;
        current.lastResolvedChoice = progress.getChoiceId();
        pendingChoice = null;
    }

    private void completeCurrent() {
        for (ChoiceEntry choice : current.choices.values()) {
            if (!choice.resolved) { throw new ProtocolException("Action completed with an unmatched confirmed choice"); }
        }
        String hash = Checksums.sha256(adapter.canonicalBytes());
        long sequence = current.command.getGlobalSequence();
        if (sequence != completedSequence + 1) { throw new ProtocolException("Completed order has a gap"); }
        current.completion = new Completion(current.command, hash);
        completedSequence = sequence;
        lastCompletedHash = hash;
        current = null;
    }

    public synchronized long getAcceptedSequence() { return acceptedSequence; }
    public synchronized long getCompletedSequence() { return completedSequence; }
    /** Historical last complete boundary, null before any completion; never current partial state. */
    public synchronized String getLastCompletedHash() { return lastCompletedHash; }
    public synchronized boolean isFailed() { return failed; }
    public synchronized PendingChoice getPendingChoice() { return pendingChoice; }

    public synchronized List<Completion> completionsAfter(long sequence) {
        if (sequence < 0 || sequence > completedSequence) { throw new IllegalArgumentException("Invalid completion cursor"); }
        List<Completion> results = new ArrayList<Completion>();
        for (long next = sequence + 1; next <= completedSequence; next++) {
            results.add(history.get(next).completion);
        }
        return Collections.unmodifiableList(results);
    }

    private void requireHealthy() {
        if (failed) { throw new ProtocolException("Action pump has failed; recovery is required"); }
    }

    private static final class Entry {
        private final OrderedCommand command;
        private final Map<Long, ChoiceEntry> choices = new HashMap<Long, ChoiceEntry>();
        private long lastResolvedChoice;
        private Completion completion;
        private Entry(OrderedCommand command) { this.command = command; }
    }

    private static final class ChoiceEntry {
        private final PlayerChoice choice;
        private boolean resolved;
        private ChoiceEntry(PlayerChoice choice) { this.choice = choice; }
    }

    public static final class PendingChoice {
        private final long actionSequence;
        private final String ownerId;
        private final long choiceId;
        private PendingChoice(long actionSequence, String ownerId, long choiceId) {
            this.actionSequence = actionSequence;
            this.ownerId = ownerId;
            this.choiceId = choiceId;
        }
        public long getActionSequence() { return actionSequence; }
        public String getOwnerId() { return ownerId; }
        public long getChoiceId() { return choiceId; }
    }

    public static final class Completion {
        private final OrderedCommand orderedCommand;
        private final String stateHash;
        private Completion(OrderedCommand orderedCommand, String stateHash) {
            this.orderedCommand = orderedCommand;
            this.stateHash = stateHash;
        }
        public long getSequence() { return orderedCommand.getGlobalSequence(); }
        public Command getCommand() { return orderedCommand.getCommand(); }
        public OrderedCommand getOrderedCommand() { return orderedCommand; }
        public String getStateHash() { return stateHash; }
    }
}
