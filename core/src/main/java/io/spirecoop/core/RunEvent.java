package io.spirecoop.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Host-confirmed outer-run lifecycle events (Lobby, Map Voting, Room Travel,
 * Combat Result Sync, Post-Combat Rewards, Rest Site, Shop, Treasure, Event).
 * Pure Java, deterministic, no Java serialization.
 */
public final class RunEvent {
    public enum Kind {
        SELECT_CHARACTER,
        LOBBY_READY,
        START_RUN,
        MAP_VOTE,
        MAP_TRAVEL,
        COMBAT_RESULT,
        CLAIM_GOLD,
        CLAIM_CARD,
        CLAIM_POTION,
        CLAIM_RELIC_REWARD,
        CLAIM_BOSS_RELIC,
        REST_ACTION,
        SHOP_BUY,
        SHOP_REMOVE,
        CLAIM_TREASURE,
        CLAIM_SAPPHIRE_KEY,
        EVENT_CHOOSE,
        LEAVE_ROOM
    }

    public final long sequence;
    public final Kind kind;
    public final String playerId;
    public final String textArg;
    public final String textArg2;
    public final long longArg;
    public final int intArg;
    public final boolean boolArg;
    public final Map<String, Integer> playerHp;
    public final Map<String, List<String>> playerPotions;
    public final Map<String, Integer> playerMaxHp;
    public final Map<String, Integer> playerGold;
    public final Map<String, List<String>> playerDeckSnapshots;

    private RunEvent(long sequence, Kind kind, String playerId, String textArg, String textArg2,
                     long longArg, int intArg, boolean boolArg,
                     Map<String, Integer> playerHp, Map<String, List<String>> playerPotions,
                     Map<String, Integer> playerMaxHp, Map<String, Integer> playerGold,
                     Map<String, List<String>> playerDeckSnapshots) {
        if (sequence < 1 || kind == null) {
            throw new IllegalArgumentException("Positive sequence and kind required");
        }
        this.sequence = sequence;
        this.kind = kind;
        this.playerId = playerId == null ? "" : playerId;
        this.textArg = textArg == null ? "" : textArg;
        this.textArg2 = textArg2 == null ? "" : textArg2;
        this.longArg = longArg;
        this.intArg = intArg;
        this.boolArg = boolArg;
        this.playerHp = copyIntMap(playerHp);
        this.playerPotions = copyListMap(playerPotions);
        this.playerMaxHp = copyIntMap(playerMaxHp);
        this.playerGold = copyIntMap(playerGold);
        this.playerDeckSnapshots = copyListMap(playerDeckSnapshots);
    }

    private RunEvent(long sequence, Kind kind, String playerId, String textArg, String textArg2,
                     long longArg, int intArg, boolean boolArg,
                     Map<String, Integer> playerHp, Map<String, List<String>> playerPotions) {
        this(sequence, kind, playerId, textArg, textArg2, longArg, intArg, boolArg,
                playerHp, playerPotions, null, null, null);
    }

    private static Map<String, Integer> copyIntMap(Map<String, Integer> src) {
        if (src == null || src.isEmpty()) { return Collections.emptyMap(); }
        return Collections.unmodifiableMap(new TreeMap<String, Integer>(src));
    }

    private static Map<String, List<String>> copyListMap(Map<String, List<String>> src) {
        if (src == null || src.isEmpty()) { return Collections.emptyMap(); }
        Map<String, List<String>> copy = new TreeMap<String, List<String>>();
        for (Map.Entry<String, List<String>> e : src.entrySet()) {
            copy.put(e.getKey(), Collections.unmodifiableList(new java.util.ArrayList<String>(e.getValue())));
        }
        return Collections.unmodifiableMap(copy);
    }

    public static RunEvent selectCharacter(long seq, String playerId, String characterClass) {
        return new RunEvent(seq, Kind.SELECT_CHARACTER, Command.checkedIdentifier(playerId, "player"),
                Command.checkedIdentifier(characterClass, "character"), "", 0, 0, false, null, null);
    }

    public static RunEvent lobbyReady(long seq, String playerId, boolean ready) {
        return new RunEvent(seq, Kind.LOBBY_READY, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, 0, ready, null, null);
    }

    public static RunEvent startRun(long seq, long seed) {
        return new RunEvent(seq, Kind.START_RUN, "", "", "", seed, 0, false, null, null);
    }

    public static RunEvent mapVote(long seq, String playerId, String nodeId) {
        return new RunEvent(seq, Kind.MAP_VOTE, Command.checkedIdentifier(playerId, "player"),
                Command.checkedIdentifier(nodeId, "nodeId"), "", 0, 0, false, null, null);
    }

    public static RunEvent mapTravel(long seq, String nodeId) {
        return new RunEvent(seq, Kind.MAP_TRAVEL, "", Command.checkedIdentifier(nodeId, "nodeId"),
                "", 0, 0, false, null, null);
    }

    public static RunEvent combatResult(long seq, long combatId, boolean victory, String combatFinalHash,
                                        Map<String, Integer> playerHp, Map<String, List<String>> playerPotions) {
        return combatResult(seq, combatId, victory, combatFinalHash, playerHp, playerPotions, null, null, null);
    }

    public static RunEvent combatResult(long seq, long combatId, boolean victory, String combatFinalHash,
                                        Map<String, Integer> playerHp, Map<String, List<String>> playerPotions,
                                        Map<String, Integer> playerMaxHp, Map<String, Integer> playerGold,
                                        Map<String, List<String>> playerDeckSnapshots) {
        if (combatId < 1 || combatFinalHash == null || !combatFinalHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid combat result metadata");
        }
        return new RunEvent(seq, Kind.COMBAT_RESULT, "", combatFinalHash, "", combatId, 0, victory,
                playerHp, playerPotions, playerMaxHp, playerGold, playerDeckSnapshots);
    }

    public static RunEvent claimGold(long seq, String playerId) {
        return new RunEvent(seq, Kind.CLAIM_GOLD, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, 0, false, null, null);
    }

    public static RunEvent claimCard(long seq, String playerId, int offerIndex) {
        return new RunEvent(seq, Kind.CLAIM_CARD, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, offerIndex, false, null, null);
    }

    public static RunEvent claimPotion(long seq, String playerId, boolean take) {
        return new RunEvent(seq, Kind.CLAIM_POTION, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, take ? 0 : -1, take, null, null);
    }

    public static RunEvent claimRelicReward(long seq, String playerId, boolean take) {
        return new RunEvent(seq, Kind.CLAIM_RELIC_REWARD, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, take ? 0 : -1, take, null, null);
    }

    public static RunEvent claimBossRelic(long seq, String playerId, int offerIndex) {
        return new RunEvent(seq, Kind.CLAIM_BOSS_RELIC, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, offerIndex, false, null, null);
    }

    public static RunEvent restAction(long seq, String playerId, String action, String deckCardId) {
        String target = deckCardId == null ? "" : deckCardId;
        if (!target.isEmpty()) { Command.checkedIdentifier(target, "deckCardId"); }
        return new RunEvent(seq, Kind.REST_ACTION, Command.checkedIdentifier(playerId, "player"),
                Command.checkedIdentifier(action, "restAction"), target, 0, 0, false, null, null);
    }

    public static RunEvent shopBuy(long seq, String playerId, int offerIndex) {
        return new RunEvent(seq, Kind.SHOP_BUY, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, offerIndex, false, null, null);
    }

    public static RunEvent shopRemove(long seq, String playerId, String deckCardId) {
        return new RunEvent(seq, Kind.SHOP_REMOVE, Command.checkedIdentifier(playerId, "player"),
                Command.checkedIdentifier(deckCardId, "deckCardId"), "", 0, 0, false, null, null);
    }

    public static RunEvent claimTreasure(long seq, String playerId) {
        return new RunEvent(seq, Kind.CLAIM_TREASURE, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, 0, false, null, null);
    }

    public static RunEvent claimSapphireKey(long seq, String playerId) {
        return new RunEvent(seq, Kind.CLAIM_SAPPHIRE_KEY, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, 0, false, null, null);
    }

    public static RunEvent eventChoose(long seq, String playerId, int optionIndex) {
        return eventChoose(seq, playerId, optionIndex, "");
    }

    public static RunEvent eventChoose(long seq, String playerId, int optionIndex, String deckCardId) {
        String target = deckCardId == null ? "" : deckCardId;
        if (!target.isEmpty()) { Command.checkedIdentifier(target, "deckCardId"); }
        return new RunEvent(seq, Kind.EVENT_CHOOSE, Command.checkedIdentifier(playerId, "player"),
                target, "", 0, optionIndex, false, null, null);
    }

    public static RunEvent leaveRoom(long seq, String playerId) {
        return new RunEvent(seq, Kind.LEAVE_ROOM, Command.checkedIdentifier(playerId, "player"),
                "", "", 0, 0, false, null, null);
    }

    public byte[] canonicalBytes() {
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(b);
            out.writeLong(sequence);
            out.writeUTF(kind.name());
            out.writeUTF(playerId);
            out.writeUTF(textArg);
            out.writeUTF(textArg2);
            out.writeLong(longArg);
            out.writeInt(intArg);
            out.writeBoolean(boolArg);
            out.writeInt(playerHp.size());
            for (Map.Entry<String, Integer> e : playerHp.entrySet()) {
                out.writeUTF(e.getKey());
                out.writeInt(e.getValue());
            }
            out.writeInt(playerPotions.size());
            for (Map.Entry<String, List<String>> e : playerPotions.entrySet()) {
                out.writeUTF(e.getKey());
                out.writeInt(e.getValue().size());
                for (String p : e.getValue()) { out.writeUTF(p); }
            }
            out.writeInt(playerMaxHp.size());
            for (Map.Entry<String, Integer> e : playerMaxHp.entrySet()) {
                out.writeUTF(e.getKey());
                out.writeInt(e.getValue());
            }
            out.writeInt(playerGold.size());
            for (Map.Entry<String, Integer> e : playerGold.entrySet()) {
                out.writeUTF(e.getKey());
                out.writeInt(e.getValue());
            }
            out.writeInt(playerDeckSnapshots.size());
            for (Map.Entry<String, List<String>> e : playerDeckSnapshots.entrySet()) {
                out.writeUTF(e.getKey());
                out.writeInt(e.getValue().size());
                for (String d : e.getValue()) { out.writeUTF(d); }
            }
            out.flush();
            return b.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
