package io.spirecoop.core;

/** Immutable host-assigned envelope. Global sequence numbers start at 1. */
public final class OrderedCommand {
    private final long globalSequence;
    private final Command command;

    public OrderedCommand(long globalSequence, Command command) {
        if (globalSequence < 1 || command == null) {
            throw new IllegalArgumentException("A positive globalSequence and command are required");
        }
        this.globalSequence = globalSequence;
        this.command = command;
    }

    public long getGlobalSequence() { return globalSequence; }
    public Command getCommand() { return command; }

    @Override
    public boolean equals(Object other) {
        if (this == other) { return true; }
        if (!(other instanceof OrderedCommand)) { return false; }
        OrderedCommand that = (OrderedCommand) other;
        return globalSequence == that.globalSequence && command.equals(that.command);
    }

    @Override
    public int hashCode() {
        return 31 * (int) (globalSequence ^ (globalSequence >>> 32)) + command.hashCode();
    }
}
