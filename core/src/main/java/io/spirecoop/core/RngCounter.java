package io.spirecoop.core;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;

/**
 * Immutable (seed, counter) snapshot of a single deterministic RNG stream.
 * Maps 1-to-1 to STS1 {@code com.megacrit.cardcrawl.random.Random(Long seed, int counter)}.
 */
public final class RngCounter {
    private final String name;
    private final long seed;
    private final int counter;

    public RngCounter(String name, long seed, int counter) {
        if (name == null || name.isEmpty() || name.length() > 64) {
            throw new IllegalArgumentException("Invalid RNG stream name: " + name);
        }
        if (counter < 0) {
            throw new IllegalArgumentException("RNG counter cannot be negative for " + name + ": " + counter);
        }
        this.name = name;
        this.seed = seed;
        this.counter = counter;
    }

    public String name() { return name; }
    public long seed() { return seed; }
    public int counter() { return counter; }

    public RngCounter withCounter(int newCounter) {
        return new RngCounter(name, seed, newCounter);
    }

    public RngCounter withSeedAndCounter(long newSeed, int newCounter) {
        return new RngCounter(name, newSeed, newCounter);
    }

    public RngCounter advance(int delta) {
        if (delta < 0) {
            throw new IllegalArgumentException("Cannot advance RNG negatively: " + delta);
        }
        long next = (long) counter + delta;
        if (next > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("RNG counter overflow for " + name);
        }
        return new RngCounter(name, seed, (int) next);
    }

    public void writeTo(DataOutputStream out) throws IOException {
        out.writeUTF(name);
        out.writeLong(seed);
        out.writeInt(counter);
    }

    public static RngCounter readFrom(DataInputStream in) throws IOException {
        String name = in.readUTF();
        long seed = in.readLong();
        int counter = in.readInt();
        return new RngCounter(name, seed, counter);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) { return true; }
        if (!(o instanceof RngCounter)) { return false; }
        RngCounter other = (RngCounter) o;
        return seed == other.seed && counter == other.counter && name.equals(other.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, Long.valueOf(seed), Integer.valueOf(counter));
    }

    @Override
    public String toString() {
        return name + "(" + seed + "#" + counter + ")";
    }
}
