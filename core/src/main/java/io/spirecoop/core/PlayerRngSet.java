package io.spirecoop.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Per-player out-of-combat RNG state modeled after STS2 {@code PlayerRngSet},
 * mapped directly to STS1 {@code AbstractDungeon}'s reward, shop, relic, event, treasure,
 * and non-combat transformation/generation RNG streams.
 *
 * <p>Each player receives an independent deterministic seed derived from {@code (runSeed, playerId)}
 * so out-of-combat choices in native STS1 screens (CombatRewardScreen, ShopScreen, CampfireUI,
 * TreasureRoom, AbstractEvent) never fight over shared RNG counters or cause desyncs.
 */
public final class PlayerRngSet {
    public static final int FORMAT_VERSION = 1;
    public static final int DEFAULT_CARD_BLIZZ = 5;

    private final String playerId;
    private final long playerSeed;
    private final RngCounter rewardsCard;     // AbstractDungeon.cardRng (out-of-combat card rewards)
    private final RngCounter rewardsPotion;   // AbstractDungeon.potionRng (out-of-combat potion rewards)
    private final RngCounter shops;           // AbstractDungeon.merchantRng (ShopScreen inventory)
    private final RngCounter relics;          // AbstractDungeon.relicRng (relic pool & rolls)
    private final RngCounter treasure;        // AbstractDungeon.treasureRng (chest tier & gold)
    private final RngCounter events;          // AbstractDungeon.eventRng (event choices / shrine rolls)
    private final RngCounter transformations; // AbstractDungeon.miscRng (out-of-combat transforms & non-combat generation)
    private final int cardBlizzRandomizer;    // AbstractDungeon.cardBlizzRandomizer
    private final int potionBlizzMod;         // AbstractRoom.blizzardPotionMod

    public PlayerRngSet(String playerId,
                        long playerSeed,
                        RngCounter rewardsCard,
                        RngCounter rewardsPotion,
                        RngCounter shops,
                        RngCounter relics,
                        RngCounter treasure,
                        RngCounter events,
                        RngCounter transformations,
                        int cardBlizzRandomizer,
                        int potionBlizzMod) {
        if (playerId == null || playerId.isEmpty() || playerId.length() > 32) {
            throw new IllegalArgumentException("Invalid playerId: " + playerId);
        }
        this.playerId = playerId;
        this.playerSeed = playerSeed;
        this.rewardsCard = requireName(rewardsCard, "rewardsCard");
        this.rewardsPotion = requireName(rewardsPotion, "rewardsPotion");
        this.shops = requireName(shops, "shops");
        this.relics = requireName(relics, "relics");
        this.treasure = requireName(treasure, "treasure");
        this.events = requireName(events, "events");
        this.transformations = requireName(transformations, "transformations");
        this.cardBlizzRandomizer = cardBlizzRandomizer;
        this.potionBlizzMod = potionBlizzMod;
    }

    private static RngCounter requireName(RngCounter c, String expected) {
        if (c == null || !expected.equals(c.name())) {
            throw new IllegalArgumentException("Expected RNG counter named '" + expected + "', got " + c);
        }
        return c;
    }

    public static long derivePlayerSeed(long runSeed, String playerId) {
        if (playerId == null || playerId.isEmpty()) {
            throw new IllegalArgumentException("Missing playerId");
        }
        long h = runSeed ^ 0x9e3779b97f4a7c15L;
        byte[] bytes = playerId.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            h = RunRngSet.mix64(h ^ ((bytes[i] & 0xffL) + 0x100L * (i + 1)));
        }
        return RunRngSet.mix64(h);
    }

    public static PlayerRngSet initial(long runSeed, String playerId) {
        long pSeed = derivePlayerSeed(runSeed, playerId);
        return new PlayerRngSet(
                playerId,
                pSeed,
                new RngCounter("rewardsCard", RunRngSet.mix64(pSeed ^ 0x43415244L), 0),
                new RngCounter("rewardsPotion", RunRngSet.mix64(pSeed ^ 0x504F544EL), 0),
                new RngCounter("shops", RunRngSet.mix64(pSeed ^ 0x53484F50L), 0),
                new RngCounter("relics", RunRngSet.mix64(pSeed ^ 0x52454C43L), 0),
                new RngCounter("treasure", RunRngSet.mix64(pSeed ^ 0x54524541L), 0),
                new RngCounter("events", RunRngSet.mix64(pSeed ^ 0x45564E54L), 0),
                new RngCounter("transformations", RunRngSet.mix64(pSeed ^ 0x5846524DL), 0),
                DEFAULT_CARD_BLIZZ,
                0
        );
    }

    public String playerId() { return playerId; }
    public long playerSeed() { return playerSeed; }
    public RngCounter rewardsCard() { return rewardsCard; }
    public RngCounter rewardsPotion() { return rewardsPotion; }
    public RngCounter shops() { return shops; }
    public RngCounter relics() { return relics; }
    public RngCounter treasure() { return treasure; }
    public RngCounter events() { return events; }
    public RngCounter transformations() { return transformations; }
    public int cardBlizzRandomizer() { return cardBlizzRandomizer; }
    public int potionBlizzMod() { return potionBlizzMod; }

    public PlayerRngSet withCounters(int cardCounter, int potionCounter, int shopCounter,
                                     int relicCounter, int treasureCounter, int eventCounter,
                                     int transformCounter, int newCardBlizz, int newPotionBlizz) {
        return new PlayerRngSet(
                playerId,
                playerSeed,
                rewardsCard.withCounter(cardCounter),
                rewardsPotion.withCounter(potionCounter),
                shops.withCounter(shopCounter),
                relics.withCounter(relicCounter),
                treasure.withCounter(treasureCounter),
                events.withCounter(eventCounter),
                transformations.withCounter(transformCounter),
                newCardBlizz,
                newPotionBlizz
        );
    }

    public PlayerRngSet copy() {
        return new PlayerRngSet(playerId, playerSeed, rewardsCard, rewardsPotion, shops,
                relics, treasure, events, transformations, cardBlizzRandomizer, potionBlizzMod);
    }

    public void writeTo(DataOutputStream out) throws IOException {
        out.writeInt(FORMAT_VERSION);
        out.writeUTF(playerId);
        out.writeLong(playerSeed);
        rewardsCard.writeTo(out);
        rewardsPotion.writeTo(out);
        shops.writeTo(out);
        relics.writeTo(out);
        treasure.writeTo(out);
        events.writeTo(out);
        transformations.writeTo(out);
        out.writeInt(cardBlizzRandomizer);
        out.writeInt(potionBlizzMod);
    }

    public static PlayerRngSet readFrom(DataInputStream in) throws IOException {
        int ver = in.readInt();
        if (ver != FORMAT_VERSION) {
            throw new IOException("Unsupported PlayerRngSet version: " + ver);
        }
        String playerId = in.readUTF();
        long playerSeed = in.readLong();
        RngCounter rewardsCard = RngCounter.readFrom(in);
        RngCounter rewardsPotion = RngCounter.readFrom(in);
        RngCounter shops = RngCounter.readFrom(in);
        RngCounter relics = RngCounter.readFrom(in);
        RngCounter treasure = RngCounter.readFrom(in);
        RngCounter events = RngCounter.readFrom(in);
        RngCounter transformations = RngCounter.readFrom(in);
        int cardBlizz = in.readInt();
        int potionBlizz = in.readInt();
        return new PlayerRngSet(playerId, playerSeed, rewardsCard, rewardsPotion, shops,
                relics, treasure, events, transformations, cardBlizz, potionBlizz);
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

    public static PlayerRngSet fromBytes(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > 4096) {
            throw new IOException("Invalid PlayerRngSet byte payload");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        PlayerRngSet set = readFrom(in);
        if (in.read() != -1) {
            throw new IOException("Trailing bytes in PlayerRngSet payload");
        }
        return set;
    }

    public byte[] canonicalBytes() {
        return toBytes();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) { return true; }
        if (!(o instanceof PlayerRngSet)) { return false; }
        PlayerRngSet other = (PlayerRngSet) o;
        return playerSeed == other.playerSeed
                && cardBlizzRandomizer == other.cardBlizzRandomizer
                && potionBlizzMod == other.potionBlizzMod
                && playerId.equals(other.playerId)
                && rewardsCard.equals(other.rewardsCard)
                && rewardsPotion.equals(other.rewardsPotion)
                && shops.equals(other.shops)
                && relics.equals(other.relics)
                && treasure.equals(other.treasure)
                && events.equals(other.events)
                && transformations.equals(other.transformations);
    }

    @Override
    public int hashCode() {
        return Objects.hash(playerId, Long.valueOf(playerSeed), rewardsCard, rewardsPotion, shops,
                relics, treasure, events, transformations, Integer.valueOf(cardBlizzRandomizer), Integer.valueOf(potionBlizzMod));
    }

    @Override
    public String toString() {
        return "PlayerRngSet{" + playerId + ", card=" + rewardsCard.counter()
                + ", pot=" + rewardsPotion.counter() + ", shop=" + shops.counter()
                + ", relic=" + relics.counter() + ", event=" + events.counter() + "}";
    }
}
