package io.spirecoop.core;

/** Game-thread contract. Implementations must preserve every suspended action's
 * native queue, phase, owner context and choice screen independently. */
public interface ResumableActionAdapter {
    void start(long actionId, Command command);
    AsyncActionAdapter.Progress poll();
    /** Called only after poll reports a stable choice boundary. */
    void suspend(long actionId);
    /** Restore the suspended context and inject the confirmed choice exactly once. */
    void resume(long actionId, PlayerChoice choice);
    void finish(long actionId);
    /** Clear suspended contexts at a confirmed combat-end boundary. */
    void cancelAll();
    /** Include ALL suspended contexts as well as shared and player game state. */
    byte[] canonicalBytes();
}
