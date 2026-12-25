package io.spirecoop.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Authoritative pre-combat / checkpoint snapshot of one player's full out-of-combat state,
 * modeled after STS2 {@code SyncPlayerDataMessage}.
 *
 * <p>Exchanged in the {@link CombatStateSynchronizer} window before entering any combat room
 * (and at save checkpoints), allowing every player to mutate their deck, HP, gold, relics,
 * potions, and keys freely in native STS1 out-of-combat screens while guaranteeing identical
 * initial state across all peers the instant combat begins.
 */
public final class PlayerSyncSnapshot {
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_DECK_SIZE = 512;
    public static final int MAX_RELICS = 256;
    public static final int MAX_POTION_SLOTS = 16;

    public static final class CardEntry {
        public final String cardId;
        public final int upgrades;
        public final int misc;
        public final boolean inBottleFlame;
        public final boolean inBottleLightning;
        public final boolean inBottleTornado;

        public CardEntry(String cardId, int upgrades, int misc,
                         boolean inBottleFlame, boolean inBottleLightning, boolean inBottleTornado) {
            if (cardId == null || cardId.isEmpty() || cardId.length() > 128) {
                throw new IllegalArgumentException("Invalid cardId: " + cardId);
            }
            if (upgrades < 0 || upgrades > 999) {
                throw new IllegalArgumentException("Invalid upgrades: " + upgrades);
            }
            this.cardId = cardId;
            this.upgrades = upgrades;
            this.misc = misc;
            this.inBottleFlame = inBottleFlame;
            this.inBottleLightning = inBottleLightning;
            this.inBottleTornado = inBottleTornado;
        }

        public CardEntry(String cardId, int upgrades, int misc) {
            this(cardId, upgrades, misc, false, false, false);
        }

        public void writeTo(DataOutputStream out) throws IOException {
            out.writeUTF(cardId);
            out.writeInt(upgrades);
            out.writeInt(misc);
            int flags = (inBottleFlame ? 1 : 0) | (inBottleLightning ? 2 : 0) | (inBottleTornado ? 4 : 0);
            out.writeByte(flags);
        }

        public static CardEntry readFrom(DataInputStream in) throws IOException {
            String id = in.readUTF();
            int upg = in.readInt();
            int misc = in.readInt();
            int flags = in.readUnsignedByte();
            return new CardEntry(id, upg, misc, (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) { return true; }
            if (!(o instanceof CardEntry)) { return false; }
            CardEntry other = (CardEntry) o;
            return upgrades == other.upgrades && misc == other.misc
                    && inBottleFlame == other.inBottleFlame
                    && inBottleLightning == other.inBottleLightning
                    && inBottleTornado == other.inBottleTornado
                    && cardId.equals(other.cardId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(cardId, Integer.valueOf(upgrades), Integer.valueOf(misc),
                    Boolean.valueOf(inBottleFlame), Boolean.valueOf(inBottleLightning), Boolean.valueOf(inBottleTornado));
        }
    }

    public static final class RelicEntry {
        public final String relicId;
        public final int counter;

        public RelicEntry(String relicId, int counter) {
            if (relicId == null || relicId.isEmpty() || relicId.length() > 128) {
                throw new IllegalArgumentException("Invalid relicId: " + relicId);
            }
            this.relicId = relicId;
            this.counter = counter;
        }

        public void writeTo(DataOutputStream out) throws IOException {
            out.writeUTF(relicId);
            out.writeInt(counter);
        }

        public static RelicEntry readFrom(DataInputStream in) throws IOException {
            return new RelicEntry(in.readUTF(), in.readInt());
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) { return true; }
            if (!(o instanceof RelicEntry)) { return false; }
            RelicEntry other = (RelicEntry) o;
            return counter == other.counter && relicId.equals(other.relicId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(relicId, Integer.valueOf(counter));
        }
    }

    private final String playerId;
    private final String characterClass;
    private final int currentHp;
    private final int maxHp;
    private final int gold;
    private final int maxOrbs;
    private final int energyPerTurn;
    private final int handSize;
    private final int potionSlots;
    private final int purgeCost;
    private final boolean hasRubyKey;
    private final boolean hasSapphireKey;
    private final boolean hasEmeraldKey;
    private final List<CardEntry> masterDeck;
    private final List<RelicEntry> relics;
    private final List<String> potions;
    private final PlayerRngSet playerRng;

    public PlayerSyncSnapshot(String playerId,
                              String characterClass,
                              int currentHp,
                              int maxHp,
                              int gold,
                              int maxOrbs,
                              int energyPerTurn,
                              int handSize,
                              int potionSlots,
                              int purgeCost,
                              boolean hasRubyKey,
                              boolean hasSapphireKey,
                              boolean hasEmeraldKey,
                              List<CardEntry> masterDeck,
                              List<RelicEntry> relics,
                              List<String> potions,
                              PlayerRngSet playerRng) {
        if (playerId == null || playerId.isEmpty() || playerId.length() > 32) {
            throw new IllegalArgumentException("Invalid playerId: " + playerId);
        }
        if (characterClass == null || characterClass.isEmpty() || characterClass.length() > 64) {
            throw new IllegalArgumentException("Invalid characterClass: " + characterClass);
        }
        if (maxHp <= 0 || currentHp < 0 || currentHp > maxHp) {
            throw new IllegalArgumentException("Invalid HP: " + currentHp + "/" + maxHp);
        }
        if (gold < 0 || maxOrbs < 0 || maxOrbs > 10 || energyPerTurn < 0 || energyPerTurn > 20
                || handSize < 1 || handSize > 20 || potionSlots < 0 || potionSlots > MAX_POTION_SLOTS || purgeCost < 0) {
            throw new IllegalArgumentException("Invalid player stats for " + playerId);
        }
        if (masterDeck == null || masterDeck.size() > MAX_DECK_SIZE) {
            throw new IllegalArgumentException("Invalid masterDeck");
        }
        if (relics == null || relics.size() > MAX_RELICS) {
            throw new IllegalArgumentException("Invalid relics");
        }
        if (potions == null || potions.size() != potionSlots) {
            throw new IllegalArgumentException("Potions list size must equal potionSlots (" + potionSlots + ")");
        }
        if (playerRng == null || !playerId.equals(playerRng.playerId())) {
            throw new IllegalArgumentException("PlayerRngSet must belong to " + playerId);
        }
        this.playerId = playerId;
        this.characterClass = characterClass;
        this.currentHp = currentHp;
        this.maxHp = maxHp;
        this.gold = gold;
        this.maxOrbs = maxOrbs;
        this.energyPerTurn = energyPerTurn;
        this.handSize = handSize;
        this.potionSlots = potionSlots;
        this.purgeCost = purgeCost;
        this.hasRubyKey = hasRubyKey;
        this.hasSapphireKey = hasSapphireKey;
        this.hasEmeraldKey = hasEmeraldKey;
        this.masterDeck = Collections.unmodifiableList(new ArrayList<CardEntry>(masterDeck));
        this.relics = Collections.unmodifiableList(new ArrayList<RelicEntry>(relics));
        List<String> cleanPotions = new ArrayList<String>(potions.size());
        for (String p : potions) {
            if (p == null || p.isEmpty() || p.length() > 128) {
                throw new IllegalArgumentException("Invalid potion id: " + p);
            }
            cleanPotions.add(p);
        }
        this.potions = Collections.unmodifiableList(cleanPotions);
        this.playerRng = playerRng.copy();
    }

    public String playerId() { return playerId; }
    public String characterClass() { return characterClass; }
    public int currentHp() { return currentHp; }
    public int maxHp() { return maxHp; }
    public int gold() { return gold; }
    public int maxOrbs() { return maxOrbs; }
    public int energyPerTurn() { return energyPerTurn; }
    public int handSize() { return handSize; }
    public int potionSlots() { return potionSlots; }
    public int purgeCost() { return purgeCost; }
    public boolean hasRubyKey() { return hasRubyKey; }
    public boolean hasSapphireKey() { return hasSapphireKey; }
    public boolean hasEmeraldKey() { return hasEmeraldKey; }
    public List<CardEntry> masterDeck() { return masterDeck; }
    public List<RelicEntry> relics() { return relics; }
    public List<String> potions() { return potions; }
    public PlayerRngSet playerRng() { return playerRng; }

    public boolean hasAllKeys() {
        return hasRubyKey && hasSapphireKey && hasEmeraldKey;
    }

    /**
     * Act 4 co-op gate rule: EVERY player in the party must individually hold all 3 keys
     * (Ruby, Sapphire, Emerald) before Act 4 (The Ending) unlocks.
     */
    public static boolean allPlayersHaveAllKeys(Collection<PlayerSyncSnapshot> party) {
        if (party == null || party.isEmpty()) { return false; }
        for (PlayerSyncSnapshot p : party) {
            if (p == null || !p.hasAllKeys()) { return false; }
        }
        return true;
    }

    public void writeTo(DataOutputStream out) throws IOException {
        out.writeInt(FORMAT_VERSION);
        out.writeUTF(playerId);
        out.writeUTF(characterClass);
        out.writeInt(currentHp);
        out.writeInt(maxHp);
        out.writeInt(gold);
        out.writeInt(maxOrbs);
        out.writeInt(energyPerTurn);
        out.writeInt(handSize);
        out.writeInt(potionSlots);
        out.writeInt(purgeCost);
        int keyBits = (hasRubyKey ? 1 : 0) | (hasSapphireKey ? 2 : 0) | (hasEmeraldKey ? 4 : 0);
        out.writeByte(keyBits);
        out.writeInt(masterDeck.size());
        for (CardEntry c : masterDeck) { c.writeTo(out); }
        out.writeInt(relics.size());
        for (RelicEntry r : relics) { r.writeTo(out); }
        for (String p : potions) { out.writeUTF(p); }
        playerRng.writeTo(out);
    }

    public static PlayerSyncSnapshot readFrom(DataInputStream in) throws IOException {
        int ver = in.readInt();
        if (ver != FORMAT_VERSION) {
            throw new IOException("Unsupported PlayerSyncSnapshot version: " + ver);
        }
        String playerId = in.readUTF();
        String cls = in.readUTF();
        int hp = in.readInt();
        int maxHp = in.readInt();
        int gold = in.readInt();
        int maxOrbs = in.readInt();
        int energy = in.readInt();
        int handSize = in.readInt();
        int potionSlots = in.readInt();
        int purgeCost = in.readInt();
        int keyBits = in.readUnsignedByte();
        int deckCount = in.readInt();
        if (deckCount < 0 || deckCount > MAX_DECK_SIZE) {
            throw new IOException("Deck size out of bounds: " + deckCount);
        }
        List<CardEntry> deck = new ArrayList<CardEntry>(deckCount);
        for (int i = 0; i < deckCount; i++) { deck.add(CardEntry.readFrom(in)); }
        int relicCount = in.readInt();
        if (relicCount < 0 || relicCount > MAX_RELICS) {
            throw new IOException("Relic count out of bounds: " + relicCount);
        }
        List<RelicEntry> relics = new ArrayList<RelicEntry>(relicCount);
        for (int i = 0; i < relicCount; i++) { relics.add(RelicEntry.readFrom(in)); }
        if (potionSlots < 0 || potionSlots > MAX_POTION_SLOTS) {
            throw new IOException("Potion slots out of bounds: " + potionSlots);
        }
        List<String> potions = new ArrayList<String>(potionSlots);
        for (int i = 0; i < potionSlots; i++) { potions.add(in.readUTF()); }
        PlayerRngSet rng = PlayerRngSet.readFrom(in);
        return new PlayerSyncSnapshot(playerId, cls, hp, maxHp, gold, maxOrbs, energy, handSize,
                potionSlots, purgeCost, (keyBits & 1) != 0, (keyBits & 2) != 0, (keyBits & 4) != 0,
                deck, relics, potions, rng);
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

    public static PlayerSyncSnapshot fromBytes(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > 65536) {
            throw new IOException("Invalid PlayerSyncSnapshot byte payload");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        PlayerSyncSnapshot snap = readFrom(in);
        if (in.read() != -1) {
            throw new IOException("Trailing bytes in PlayerSyncSnapshot payload");
        }
        return snap;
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
        if (!(o instanceof PlayerSyncSnapshot)) { return false; }
        PlayerSyncSnapshot other = (PlayerSyncSnapshot) o;
        return currentHp == other.currentHp && maxHp == other.maxHp && gold == other.gold
                && maxOrbs == other.maxOrbs && energyPerTurn == other.energyPerTurn
                && handSize == other.handSize && potionSlots == other.potionSlots
                && purgeCost == other.purgeCost
                && hasRubyKey == other.hasRubyKey && hasSapphireKey == other.hasSapphireKey
                && hasEmeraldKey == other.hasEmeraldKey
                && playerId.equals(other.playerId) && characterClass.equals(other.characterClass)
                && masterDeck.equals(other.masterDeck) && relics.equals(other.relics)
                && potions.equals(other.potions) && playerRng.equals(other.playerRng);
    }

    @Override
    public int hashCode() {
        return Objects.hash(playerId, characterClass, Integer.valueOf(currentHp), Integer.valueOf(maxHp),
                Integer.valueOf(gold), Integer.valueOf(maxOrbs), Integer.valueOf(energyPerTurn),
                Integer.valueOf(handSize), Integer.valueOf(potionSlots), Integer.valueOf(purgeCost),
                Boolean.valueOf(hasRubyKey), Boolean.valueOf(hasSapphireKey), Boolean.valueOf(hasEmeraldKey),
                masterDeck, relics, potions, playerRng);
    }
}
