package io.spirecoop.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;

/**
 * Shared party-level RNG state modeled after STS2 {@code RunRngSet},
 * mapped directly to STS1 {@code AbstractDungeon}'s shared map, encounter, and in-combat RNG streams.
 *
 * <p>Unlike per-player out-of-combat streams ({@link PlayerRngSet}), {@code RunRngSet} advances
 * continuously across floors and combats, is snapshotted by the Host in
 * {@link CombatStateSynchronizer} before every combat, and is persisted in co-op run saves.
 */
public final class RunRngSet {
    public static final int FORMAT_VERSION = 1;

    private final long runSeed;
    private final RngCounter map;           // AbstractDungeon.mapRng (shared Act map layout)
    private final RngCounter monster;       // AbstractDungeon.monsterRng (shared encounter rolls)
    private final RngCounter monsterHp;     // AbstractDungeon.monsterHpRng (shared monster max HP rolls)
    private final RngCounter ai;            // AbstractDungeon.aiRng (shared monster AI rolls)
    private final RngCounter shuffle;       // AbstractDungeon.shuffleRng (shared draw pile shuffles)
    private final RngCounter cardRandom;    // AbstractDungeon.cardRandomRng (in-combat card generation/selection/costs/targets)
    private final RngCounter combatMisc;    // AbstractDungeon.miscRng (in-combat misc/orb rolls)
    private final RngCounter combatPotion;  // AbstractDungeon.potionRng (in-combat potion generation, e.g. Alchemize)

    public RunRngSet(long runSeed,
                     RngCounter map,
                     RngCounter monster,
                     RngCounter monsterHp,
                     RngCounter ai,
                     RngCounter shuffle,
                     RngCounter cardRandom,
                     RngCounter combatMisc,
                     RngCounter combatPotion) {
        this.runSeed = runSeed;
        this.map = requireName(map, "map");
        this.monster = requireName(monster, "monster");
        this.monsterHp = requireName(monsterHp, "monsterHp");
        this.ai = requireName(ai, "ai");
        this.shuffle = requireName(shuffle, "shuffle");
        this.cardRandom = requireName(cardRandom, "cardRandom");
        this.combatMisc = requireName(combatMisc, "combatMisc");
        this.combatPotion = requireName(combatPotion, "combatPotion");
    }

    private static RngCounter requireName(RngCounter c, String expected) {
        if (c == null || !expected.equals(c.name())) {
            throw new IllegalArgumentException("Expected RNG counter named '" + expected + "', got " + c);
        }
        return c;
    }

    /**
     * Creates initial run-level RNG streams matching STS1 {@code AbstractDungeon.generateSeeds()}
     * baseline seeding for map/monster/combat streams, with a distinct deterministic salt for
     * {@code combatPotion} so in-combat potion generation never collides with out-of-combat reward potions.
     */
    public static RunRngSet initial(long runSeed) {
        return new RunRngSet(
                runSeed,
                new RngCounter("map", runSeed, 0),
                new RngCounter("monster", runSeed, 0),
                new RngCounter("monsterHp", runSeed, 0),
                new RngCounter("ai", runSeed, 0),
                new RngCounter("shuffle", runSeed, 0),
                new RngCounter("cardRandom", runSeed, 0),
                new RngCounter("combatMisc", runSeed, 0),
                new RngCounter("combatPotion", mix64(runSeed ^ 0x504F54494F4E434CL), 0)
        );
    }

    public static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    public long runSeed() { return runSeed; }
    public RngCounter map() { return map; }
    public RngCounter monster() { return monster; }
    public RngCounter monsterHp() { return monsterHp; }
    public RngCounter ai() { return ai; }
    public RngCounter shuffle() { return shuffle; }
    public RngCounter cardRandom() { return cardRandom; }
    public RngCounter combatMisc() { return combatMisc; }
    public RngCounter combatPotion() { return combatPotion; }

    public RunRngSet withCombatCounters(int monsterHpCounter, int aiCounter, int shuffleCounter,
                                        int cardRandomCounter, int combatMiscCounter, int combatPotionCounter) {
        return new RunRngSet(
                runSeed,
                map,
                monster,
                monsterHp.withCounter(monsterHpCounter),
                ai.withCounter(aiCounter),
                shuffle.withCounter(shuffleCounter),
                cardRandom.withCounter(cardRandomCounter),
                combatMisc.withCounter(combatMiscCounter),
                combatPotion.withCounter(combatPotionCounter)
        );
    }

    public RunRngSet withMapAndMonster(RngCounter newMap, RngCounter newMonster) {
        return new RunRngSet(runSeed, newMap, newMonster, monsterHp, ai, shuffle, cardRandom, combatMisc, combatPotion);
    }

    public RunRngSet copy() {
        return new RunRngSet(runSeed, map, monster, monsterHp, ai, shuffle, cardRandom, combatMisc, combatPotion);
    }

    public void writeTo(DataOutputStream out) throws IOException {
        out.writeInt(FORMAT_VERSION);
        out.writeLong(runSeed);
        map.writeTo(out);
        monster.writeTo(out);
        monsterHp.writeTo(out);
        ai.writeTo(out);
        shuffle.writeTo(out);
        cardRandom.writeTo(out);
        combatMisc.writeTo(out);
        combatPotion.writeTo(out);
    }

    public static RunRngSet readFrom(DataInputStream in) throws IOException {
        int ver = in.readInt();
        if (ver != FORMAT_VERSION) {
            throw new IOException("Unsupported RunRngSet version: " + ver);
        }
        long runSeed = in.readLong();
        return new RunRngSet(
                runSeed,
                RngCounter.readFrom(in),
                RngCounter.readFrom(in),
                RngCounter.readFrom(in),
                RngCounter.readFrom(in),
                RngCounter.readFrom(in),
                RngCounter.readFrom(in),
                RngCounter.readFrom(in),
                RngCounter.readFrom(in)
        );
    }

    public byte[] toBytes() {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            writeTo(out);
            out.flush();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static RunRngSet fromBytes(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > 4096) {
            throw new IOException("Invalid RunRngSet byte payload");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        RunRngSet set = readFrom(in);
        if (in.read() != -1) {
            throw new IOException("Trailing bytes in RunRngSet payload");
        }
        return set;
    }

    public byte[] canonicalBytes() {
        return toBytes();
    }

    public String checksum() {
        return Checksums.sha256(canonicalBytes());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) { return true; }
        if (!(o instanceof RunRngSet)) { return false; }
        RunRngSet other = (RunRngSet) o;
        return runSeed == other.runSeed
                && map.equals(other.map)
                && monster.equals(other.monster)
                && monsterHp.equals(other.monsterHp)
                && ai.equals(other.ai)
                && shuffle.equals(other.shuffle)
                && cardRandom.equals(other.cardRandom)
                && combatMisc.equals(other.combatMisc)
                && combatPotion.equals(other.combatPotion);
    }

    @Override
    public int hashCode() {
        return Objects.hash(Long.valueOf(runSeed), map, monster, monsterHp, ai, shuffle, cardRandom, combatMisc, combatPotion);
    }

    @Override
    public String toString() {
        return "RunRngSet{seed=" + runSeed + ", map=" + map.counter() + ", monster=" + monster.counter()
                + ", hp=" + monsterHp.counter() + ", ai=" + ai.counter() + ", shuffle=" + shuffle.counter()
                + ", cardRand=" + cardRandom.counter() + ", misc=" + combatMisc.counter()
                + ", pot=" + combatPotion.counter() + "}";
    }
}
