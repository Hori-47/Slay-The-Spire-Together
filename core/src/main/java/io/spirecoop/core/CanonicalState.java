package io.spirecoop.core;

/**
 * Game-adapter boundary. Implementations must not depend on local UI, clocks or frame rate.
 * apply must finish the deterministic action before returning. Merely scheduling an
 * asynchronous game animation/action queue does not satisfy this interface.
 * canonicalBytes must cover all simulation state (including RNG state), in stable order.
 * It must be side-effect free and must not use default Java object serialization.
 */
public interface CanonicalState {
    void apply(Command command);
    byte[] canonicalBytes();
}
