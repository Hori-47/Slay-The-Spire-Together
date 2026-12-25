package io.spirecoop.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Deterministic STS2-inspired cooperative run state machine (pure Java, no game objects).
 * Supports 1-3 Act progression (Lobby -> Shared Map Voting -> Combat / Rewards / Rest /
 * Shop / Treasure / Event -> Act Boss -> Boss Relic Reward -> Next Act -> Final Victory)
 * plus deterministic Save/Load snapshots at MAP_SELECT boundaries.
 */
public final class CoopRunState {
    public enum Phase {
        LOBBY, NEOW, MAP_SELECT, COMBAT, REWARDS, BOSS_REWARD, REST, SHOP, TREASURE, EVENT, RUN_VICTORY, RUN_DEFEAT
    }

    public enum RoomKind {
        MONSTER, ELITE, BOSS, REST, SHOP, TREASURE, EVENT
    }

    public enum MapMode {
        COMPACT, VANILLA_15
    }

    public static final class DeckCard {
        public final String stableId;
        public final String cardId;
        public int upgrades;
        public int misc;

        public DeckCard(String stableId, String cardId, int upgrades) {
            this(stableId, cardId, upgrades, 0);
        }

        public DeckCard(String stableId, String cardId, int upgrades, int misc) {
            this.stableId = Command.checkedIdentifier(stableId, "stableId");
            this.cardId = Command.checkedIdentifier(cardId, "cardId");
            if (upgrades < 0) { throw new IllegalArgumentException("Negative upgrades"); }
            this.upgrades = upgrades;
            this.misc = misc;
        }
    }

    public static final class MapNode {
        public final String id;
        public final int floor;
        public final int col;
        public final RoomKind kind;
        public final String encounterId;
        public final List<String> nextNodes;
        public final boolean burningElite;

        public MapNode(String id, int floor, RoomKind kind, String encounterId, List<String> nextNodes) {
            this(id, floor, 0, kind, encounterId, nextNodes, false);
        }

        public MapNode(String id, int floor, RoomKind kind, String encounterId, List<String> nextNodes, boolean burningElite) {
            this(id, floor, 0, kind, encounterId, nextNodes, burningElite);
        }

        public MapNode(String id, int floor, int col, RoomKind kind, String encounterId, List<String> nextNodes, boolean burningElite) {
            this.id = id;
            this.floor = floor;
            this.col = col;
            this.kind = kind;
            this.encounterId = encounterId == null ? "" : encounterId;
            this.nextNodes = Collections.unmodifiableList(new ArrayList<String>(nextNodes));
            this.burningElite = burningElite;
        }
    }

    public static final class ShopOffer {
        public final String kind; // "CARD", "POTION", or "RELIC"
        public final String itemId;
        public final int price;
        public boolean sold;

        public ShopOffer(String kind, String itemId, int price) {
            this.kind = kind;
            this.itemId = itemId;
            this.price = price;
        }
    }

    public static final class PlayerProfile {
        public final String id;
        public String characterClass = "";
        public boolean lobbyReady;
        public int currentHp;
        public int maxHp;
        public int gold;
        public int energyMaster = 3;
        public int potionSlots = 3;
        public int shopRemovalCount;
        public boolean rubyKey;
        public boolean sapphireKey;
        public boolean emeraldKey;
        public final List<String> potions = new ArrayList<String>();
        public final List<String> relics = new ArrayList<String>();
        public final List<DeckCard> masterDeck = new ArrayList<DeckCard>();
        public int nextDeckSeq;

        // Per-room transient state
        public String votedNodeId = "";
        public boolean roomLeft;
        public int rewardGold;
        public boolean rewardGoldClaimed;
        public final List<String> rewardCardOffers = new ArrayList<String>();
        public boolean rewardCardResolved;
        public String rewardPotion = "";
        public boolean rewardPotionResolved;
        public String rewardRelic = "";
        public boolean rewardRelicResolved;
        public final List<String> bossRelicOffers = new ArrayList<String>();
        public boolean bossRelicResolved;
        public boolean restActionTaken;
        public final List<ShopOffer> shopOffers = new ArrayList<ShopOffer>();
        public boolean shopRemovalUsed;
        public String treasureRelic = "";
        public boolean treasureClaimed;
        public String currentEventId = "";
        public boolean eventResolved;

        PlayerProfile(String id) {
            this.id = id;
        }

        public boolean hasAllKeys() {
            return rubyKey && sapphireKey && emeraldKey;
        }
    }

    private static final int SHOP_REMOVE_COST = 75;
    private static final int MAX_EVENTS = 16384;
    private static final String SAVE_HEADER_V1 = "coop-run-save/v1";
    private static final String SAVE_HEADER_V2 = "coop-run-save/v2";
    private static final String SAVE_HEADER_V3 = "coop-run-save/v3";
    private static final String SAVE_HEADER = "coop-run-save/v4";

    private final String sessionId;
    private final int targetActs;
    private final MapMode mapMode;
    private final int ascensionLevel;
    private final TreeMap<String, PlayerProfile> players = new TreeMap<String, PlayerProfile>();
    private final LinkedHashMap<String, MapNode> mapNodes = new LinkedHashMap<String, MapNode>();
    private final LinkedHashMap<Long, byte[]> journal = new LinkedHashMap<Long, byte[]>();

    private Phase phase = Phase.LOBBY;
    private long seed;
    private int act = 1;
    private int floor;
    private int act3BossesDefeated;
    private String currentNodeId = "";
    private long combatCounter;
    private long acceptedSequence;
    private String lastCombatHash = "";

    public CoopRunState(String sessionId, Collection<String> roster) {
        this(sessionId, roster, 1, MapMode.COMPACT, 0);
    }

    public CoopRunState(String sessionId, Collection<String> roster, int targetActs) {
        this(sessionId, roster, targetActs, MapMode.COMPACT, 0);
    }

    public CoopRunState(String sessionId, Collection<String> roster, int targetActs, MapMode mapMode) {
        this(sessionId, roster, targetActs, mapMode, 0);
    }

    public CoopRunState(String sessionId, Collection<String> roster, int targetActs, MapMode mapMode, int ascensionLevel) {
        this.sessionId = Command.checkedIdentifier(sessionId, "session");
        if (roster == null || roster.size() < 2 || roster.size() > 4) {
            throw new IllegalArgumentException("Co-op run requires 2-4 players");
        }
        if (targetActs < 1 || targetActs > 4) {
            throw new IllegalArgumentException("targetActs must be 1..4");
        }
        if (ascensionLevel < 0 || ascensionLevel > 20) {
            throw new IllegalArgumentException("ascensionLevel must be 0..20");
        }
        this.targetActs = targetActs;
        this.mapMode = mapMode == null ? MapMode.COMPACT : mapMode;
        this.ascensionLevel = ascensionLevel;
        for (String id : roster) {
            Command.checkedIdentifier(id, "player");
            if (players.put(id, new PlayerProfile(id)) != null) {
                throw new IllegalArgumentException("Duplicate player: " + id);
            }
        }
        buildActMap(1);
    }

    private void buildActMap(int actNum) {
        mapNodes.clear();
        if (actNum == 4) {
            buildAct4EndingMap();
            return;
        }
        if (mapMode == MapMode.VANILLA_15) {
            buildVanilla15ActMap(actNum);
            return;
        }
        if (actNum == 1) {
            addNode(new MapNode("f1-monster", 1, RoomKind.MONSTER, "act1-slimes", Arrays.asList("f2-rest", "f2-shop")));
            addNode(new MapNode("f2-rest", 2, RoomKind.REST, "", Arrays.asList("f3-event", "f3-treasure")));
            addNode(new MapNode("f2-shop", 2, RoomKind.SHOP, "", Arrays.asList("f3-event", "f3-treasure")));
            addNode(new MapNode("f3-event", 3, RoomKind.EVENT, "shrine-choice", Arrays.asList("f4-monster", "f4-elite")));
            addNode(new MapNode("f3-treasure", 3, RoomKind.TREASURE, "", Arrays.asList("f4-monster", "f4-elite")));
            addNode(new MapNode("f4-monster", 4, RoomKind.MONSTER, "act1-cultist-slime", Collections.singletonList("f5-boss")));
            addNode(new MapNode("f4-elite", 4, RoomKind.ELITE, "act1-elite-nob", Collections.singletonList("f5-boss"), targetActs == 4));
            addNode(new MapNode("f5-boss", 5, RoomKind.BOSS, "act1-boss-slime", Collections.<String>emptyList()));
        } else if (actNum == 2) {
            addNode(new MapNode("a2-f6-monster", 6, RoomKind.MONSTER, "act2-chosen-mugger", Arrays.asList("a2-f7-shop", "a2-f7-rest")));
            addNode(new MapNode("a2-f7-shop", 7, RoomKind.SHOP, "", Arrays.asList("a2-f8-event", "a2-f8-treasure")));
            addNode(new MapNode("a2-f7-rest", 7, RoomKind.REST, "", Arrays.asList("a2-f8-event", "a2-f8-treasure")));
            addNode(new MapNode("a2-f8-event", 8, RoomKind.EVENT, "city-shrine", Collections.singletonList("a2-f9-boss")));
            addNode(new MapNode("a2-f8-treasure", 8, RoomKind.TREASURE, "", Collections.singletonList("a2-f9-boss")));
            addNode(new MapNode("a2-f9-boss", 9, RoomKind.BOSS, "act2-boss-parasite", Collections.<String>emptyList()));
        } else {
            addNode(new MapNode("a3-f10-monster", 10, RoomKind.MONSTER, "act3-spiker-repulsor", Arrays.asList("a3-f11-rest", "a3-f11-shop")));
            addNode(new MapNode("a3-f11-rest", 11, RoomKind.REST, "", Collections.singletonList("a3-f12-boss")));
            addNode(new MapNode("a3-f11-shop", 11, RoomKind.SHOP, "", Collections.singletonList("a3-f12-boss")));
            addNode(new MapNode("a3-f12-boss", 12, RoomKind.BOSS, "act3-boss-orbwalker", Collections.<String>emptyList()));
        }
    }

    private void buildAct4EndingMap() {
        int base = mapMode == MapMode.VANILLA_15 ? 48 : 12;
        addNode(new MapNode("a4-f" + (base + 1) + "-rest", base + 1, RoomKind.REST, "",
                Collections.singletonList("a4-f" + (base + 2) + "-shop")));
        addNode(new MapNode("a4-f" + (base + 2) + "-shop", base + 2, RoomKind.SHOP, "",
                Collections.singletonList("a4-f" + (base + 3) + "-elite")));
        addNode(new MapNode("a4-f" + (base + 3) + "-elite", base + 3, RoomKind.ELITE, "act4-shield-spear",
                Collections.singletonList("a4-f" + (base + 4) + "-boss")));
        addNode(new MapNode("a4-f" + (base + 4) + "-boss", base + 4, RoomKind.BOSS, "act4-boss-heart",
                Collections.<String>emptyList()));
    }

    private void buildVanilla15ActMap(int actNum) {
        int baseFloor = (actNum - 1) * 16;
        String bossId = "a" + actNum + "-f" + (baseFloor + 16) + "-boss";
        int bRoll = positiveMod(mix(seed, actNum, 77, 1), 3);
        String bossEncounter;
        if (actNum == 1) {
            bossEncounter = bRoll == 0 ? "act1-boss-guardian" : bRoll == 1 ? "act1-boss-hexaghost" : "act1-boss-slimeboss";
        } else if (actNum == 2) {
            bossEncounter = bRoll == 0 ? "act2-boss-champ" : bRoll == 1 ? "act2-boss-automaton" : "act2-boss-collector";
        } else {
            bossEncounter = bRoll == 0 ? "act3-boss-donudeca" : bRoll == 1 ? "act3-boss-timeeater" : "act3-boss-awakened";
        }

        // Authentic 7-column (cols 0..6) non-crossing 15-floor procedural map
        boolean[][] active = new boolean[16][7];
        @SuppressWarnings("unchecked")
        TreeSet<Integer>[][] edges = new TreeSet[16][7];
        for (int r = 1; r <= 15; r++) {
            for (int c = 0; c < 7; c++) { edges[r][c] = new TreeSet<Integer>(); }
        }
        for (int path = 0; path < 6; path++) {
            int col = path < 3 ? Math.min(6, path * 2 + positiveMod(mix(seed, actNum, path, 11), 2))
                    : positiveMod(mix(seed, actNum, path, 12), 7);
            active[1][col] = true;
            for (int row = 1; row < 15; row++) {
                int minC = Math.max(0, col - 1);
                int maxC = Math.min(6, col + 1);
                for (int other = 0; other < col; other++) {
                    for (int dst : edges[row][other]) { if (dst > minC) { minC = dst; } }
                }
                for (int other = col + 1; other < 7; other++) {
                    for (int dst : edges[row][other]) { if (dst < maxC) { maxC = dst; } }
                }
                int nextCol = minC >= maxC ? minC
                        : minC + positiveMod(mix(seed, actNum * 100 + row, path * 10 + col, 44), maxC - minC + 1);
                edges[row][col].add(nextCol);
                active[row + 1][nextCol] = true;
                col = nextCol;
            }
        }

        int eliteChance = ascensionLevel >= 1 ? 26 : 18;
        RoomKind[][] kinds = new RoomKind[16][7];
        List<int[]> eliteCoords = new ArrayList<int[]>();
        for (int row = 1; row <= 15; row++) {
            for (int col = 0; col < 7; col++) {
                if (!active[row][col]) { continue; }
                RoomKind kind;
                if (row == 1) { kind = RoomKind.MONSTER; }
                else if (row == 9) { kind = RoomKind.TREASURE; }
                else if (row == 15) { kind = RoomKind.REST; }
                else {
                    int r = positiveMod(mix(seed, actNum * 100 + row, col, 33), 100);
                    if (row >= 6 && r < eliteChance) { kind = RoomKind.ELITE; }
                    else if (r < 54) { kind = RoomKind.MONSTER; }
                    else if (r < 76) { kind = RoomKind.EVENT; }
                    else if (r < 85) { kind = RoomKind.SHOP; }
                    else if (row >= 6 && row < 14) { kind = RoomKind.REST; }
                    else { kind = RoomKind.MONSTER; }
                    // Prevent consecutive ELITE / SHOP / REST along any parent edge
                    if (kind == RoomKind.ELITE || kind == RoomKind.SHOP || kind == RoomKind.REST) {
                        for (int pc = 0; pc < 7; pc++) {
                            if (active[row - 1][pc] && edges[row - 1][pc].contains(col) && kinds[row - 1][pc] == kind) {
                                kind = RoomKind.MONSTER;
                                break;
                            }
                        }
                    }
                }
                kinds[row][col] = kind;
                if (kind == RoomKind.ELITE) { eliteCoords.add(new int[]{row, col}); }
            }
        }
        // Ensure at least one Elite exists on rows 6..13 so Burning Elite can always spawn in 4-Act mode
        int burnRow = -1, burnCol = -1;
        boolean needBurningElite = targetActs == 4 && !allPlayersHaveEmeraldKey();
        if (needBurningElite) {
            if (eliteCoords.isEmpty()) {
                for (int col = 0; col < 7; col++) {
                    if (active[11][col]) { kinds[11][col] = RoomKind.ELITE; eliteCoords.add(new int[]{11, col}); break; }
                }
            }
            if (!eliteCoords.isEmpty()) {
                int[] pick = eliteCoords.get(positiveMod(mix(seed, actNum, 88, 2), eliteCoords.size()));
                burnRow = pick[0]; burnCol = pick[1];
            }
        }

        for (int row = 1; row <= 15; row++) {
            int fl = baseFloor + row;
            for (int col = 0; col < 7; col++) {
                if (!active[row][col]) { continue; }
                String id = "a" + actNum + "-f" + fl + "-c" + col;
                RoomKind kind = kinds[row][col];
                boolean isBurning = (row == burnRow && col == burnCol);
                String enc = encounterFor(actNum, kind, row, col);
                List<String> next = new ArrayList<String>();
                if (row == 15) {
                    next.add(bossId);
                } else {
                    int nextFl = fl + 1;
                    for (int nc : edges[row][col]) {
                        next.add("a" + actNum + "-f" + nextFl + "-c" + nc);
                    }
                }
                addNode(new MapNode(id, fl, col, kind, enc, next, isBurning));
            }
        }
        addNode(new MapNode(bossId, baseFloor + 16, 3, RoomKind.BOSS, bossEncounter, Collections.<String>emptyList(), false));
    }

    private String encounterFor(int actNum, RoomKind kind, int row, int col) {
        long h = mix(seed, actNum * 100 + row, col, 55);
        if (kind == RoomKind.ELITE) {
            String[] a1 = {"act1-elite-nob", "act1-elite-lagavulin", "act1-elite-sentries"};
            String[] a2 = {"act2-elite-stabbing", "act2-elite-leader", "act2-elite-slavers"};
            String[] a3 = {"act3-elite-gianthead", "act3-elite-nemesis", "act3-elite-reptomancer"};
            String[] pool = actNum == 1 ? a1 : actNum == 2 ? a2 : a3;
            return pool[positiveMod(h, pool.length)];
        }
        if (kind == RoomKind.MONSTER) {
            boolean easy = (actNum == 1 && row <= 3) || (actNum >= 2 && row <= 2);
            String[] pool;
            if (actNum == 1) {
                pool = easy
                        ? new String[]{"act1-cultist", "act1-jawworm", "act1-louses2", "act1-small-slimes"}
                        : new String[]{"act1-slimes", "act1-cultist-slime", "act1-looters", "act1-fungi",
                                "act1-slavers", "act1-large-slime", "act1-gremlin-gang", "act1-louses3",
                                "act1-exordium-thugs", "act1-exordium-wildlife", "act1-slime-horde"};
            } else if (actNum == 2) {
                pool = easy
                        ? new String[]{"act2-byrds", "act2-spheric", "act2-chosen-alone", "act2-parasite-alone", "act2-mugger-looter"}
                        : new String[]{"act2-chosen-mugger", "act2-boss-parasite", "act2-snakeplant", "act2-snecko",
                                "act2-centurion-healer", "act2-bandits", "act2-chosen-byrd", "act2-chosen-cultist",
                                "act2-parasite-fungi", "act2-sentry-spheric"};
            } else {
                pool = easy
                        ? new String[]{"act3-darklings", "act3-orbwalker-single", "act3-3shapes"}
                        : new String[]{"act3-spiker-repulsor", "act3-boss-orbwalker", "act3-maw", "act3-spiregrowth",
                                "act3-writhing", "act3-transient", "act3-4shapes", "act3-2orbwalkers"};
            }
            return pool[positiveMod(h, pool.length)];
        }
        if (kind == RoomKind.EVENT) {
            List<VanillaContentCatalog.VanillaEventDef> evs = VanillaContentCatalog.eventsForAct(actNum);
            return evs.get(positiveMod(h, evs.size())).id;
        }
        return "";
    }

    private List<String> startNodesForAct(int actNum) {
        if (actNum == 4) {
            int base = mapMode == MapMode.VANILLA_15 ? 48 : 12;
            return Collections.singletonList("a4-f" + (base + 1) + "-rest");
        }
        if (mapMode == MapMode.VANILLA_15) {
            int fl = (actNum - 1) * 16 + 1;
            List<String> starts = new ArrayList<String>();
            for (int col = 0; col < 7; col++) {
                String id = "a" + actNum + "-f" + fl + "-c" + col;
                if (mapNodes.containsKey(id)) { starts.add(id); }
            }
            return starts;
        }
        if (actNum == 1) { return Collections.singletonList("f1-monster"); }
        if (actNum == 2) { return Collections.singletonList("a2-f6-monster"); }
        return Collections.singletonList("a3-f10-monster");
    }

    private void addNode(MapNode node) {
        mapNodes.put(node.id, node);
    }

    /** Applies a host-confirmed RunEvent. Exact retry returns false; invalid/conflicting throws ProtocolException. */
    public synchronized boolean apply(RunEvent event) {
        if (event == null) { throw new ProtocolException("Missing run event"); }
        byte[] encoded = event.canonicalBytes();
        byte[] prev = journal.get(event.sequence);
        if (prev != null) {
            if (!Arrays.equals(prev, encoded)) { throw new ProtocolException("Conflicting run event retry"); }
            return false;
        }
        if (event.sequence != acceptedSequence + 1) {
            throw new ProtocolException("Run event sequence gap: expected " + (acceptedSequence + 1) + ", got " + event.sequence);
        }
        if (journal.size() >= MAX_EVENTS) {
            throw new ProtocolException("Run journal capacity exceeded");
        }
        if (phase == Phase.RUN_VICTORY || phase == Phase.RUN_DEFEAT) {
            throw new ProtocolException("Run already finished: " + phase);
        }

        switch (event.kind) {
            case SELECT_CHARACTER: {
                requirePhase(Phase.LOBBY);
                PlayerProfile p = requirePlayer(event.playerId);
                if (!isVanillaClass(event.textArg)) { throw new ProtocolException("Unknown vanilla class: " + event.textArg); }
                p.characterClass = event.textArg;
                p.lobbyReady = false;
                break;
            }
            case LOBBY_READY: {
                requirePhase(Phase.LOBBY);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.characterClass.isEmpty()) { throw new ProtocolException("Select character before ready"); }
                p.lobbyReady = event.boolArg;
                break;
            }
            case START_RUN: {
                requirePhase(Phase.LOBBY);
                if (!allLobbyReady()) { throw new ProtocolException("All players must select character and ready up"); }
                seed = event.longArg;
                for (PlayerProfile p : players.values()) {
                    initializeStarterProfile(p);
                }
                act = 1;
                floor = 0;
                act3BossesDefeated = 0;
                currentNodeId = "";
                buildActMap(1);
                resetRoomState();
                clearVotes();
                phase = mapMode == MapMode.VANILLA_15 ? Phase.NEOW : Phase.MAP_SELECT;
                break;
            }
            case MAP_VOTE: {
                requirePhase(Phase.MAP_SELECT);
                PlayerProfile p = requirePlayer(event.playerId);
                if (!validNextNodes().contains(event.textArg)) {
                    throw new ProtocolException("Invalid map vote target: " + event.textArg);
                }
                p.votedNodeId = event.textArg;
                break;
            }
            case MAP_TRAVEL: {
                requirePhase(Phase.MAP_SELECT);
                if (!allVoted()) { throw new ProtocolException("All players must vote before travel"); }
                String expectedWinner = resolveVotedNode();
                if (!expectedWinner.equals(event.textArg)) {
                    throw new ProtocolException("Map travel node disagrees with deterministic vote resolution: expected " + expectedWinner);
                }
                MapNode target = mapNodes.get(expectedWinner);
                currentNodeId = target.id;
                floor = target.floor;
                clearVotes();
                enterRoom(target);
                break;
            }
            case COMBAT_RESULT: {
                requirePhase(Phase.COMBAT);
                if (event.longArg != combatCounter) {
                    throw new ProtocolException("Combat result generation mismatch");
                }
                if (event.playerHp.size() != players.size() || event.playerPotions.size() != players.size()) {
                    throw new ProtocolException("Combat result must cover every player");
                }
                if (!event.playerMaxHp.isEmpty() && event.playerMaxHp.size() != players.size()) {
                    throw new ProtocolException("Combat maxHp writeback must cover every player");
                }
                if (!event.playerGold.isEmpty() && event.playerGold.size() != players.size()) {
                    throw new ProtocolException("Combat gold writeback must cover every player");
                }
                if (!event.playerDeckSnapshots.isEmpty() && event.playerDeckSnapshots.size() != players.size()) {
                    throw new ProtocolException("Combat deck writeback must cover every player");
                }
                for (PlayerProfile p : players.values()) {
                    int effMaxHp = event.playerMaxHp.isEmpty() ? p.maxHp : event.playerMaxHp.get(p.id);
                    Integer hp = event.playerHp.get(p.id);
                    List<String> pots = event.playerPotions.get(p.id);
                    if (effMaxHp < 1 || hp == null || hp < 0 || hp > effMaxHp || pots == null || pots.size() != p.potionSlots) {
                        throw new ProtocolException("Invalid post-combat player state for " + p.id);
                    }
                }
                for (PlayerProfile p : players.values()) {
                    if (!event.playerMaxHp.isEmpty()) {
                        p.maxHp = event.playerMaxHp.get(p.id);
                    }
                    p.currentHp = event.playerHp.get(p.id);
                    if (!event.playerGold.isEmpty()) {
                        int newGold = Math.max(0, event.playerGold.get(p.id));
                        p.gold = p.relics.contains("Ectoplasm") ? Math.min(p.gold, newGold) : newGold;
                    }
                    p.potions.clear();
                    p.potions.addAll(event.playerPotions.get(p.id));
                    if (!event.playerDeckSnapshots.isEmpty()) {
                        applyDeckSnapshot(p, event.playerDeckSnapshots.get(p.id));
                    }
                }
                lastCombatHash = event.textArg;
                MapNode finishedNode = mapNodes.get(currentNodeId);
                if (!event.boolArg) {
                    phase = Phase.RUN_DEFEAT;
                } else {
                    if (finishedNode.burningElite) {
                        for (PlayerProfile p : players.values()) { p.emeraldKey = true; }
                    }
                    if (finishedNode.kind == RoomKind.BOSS) {
                        if (act < targetActs && act < 3) {
                            enterBossReward();
                        } else if (act == 3 && ascensionLevel >= 20 && act3BossesDefeated == 0) {
                            act3BossesDefeated = 1;
                            String secondBossEnc = pickSecondAct3Boss(finishedNode.encounterId);
                            String secondNodeId = "a3-f" + floor + "-boss2";
                            MapNode boss2 = new MapNode(secondNodeId, floor, RoomKind.BOSS, secondBossEnc, Collections.<String>emptyList());
                            mapNodes.put(secondNodeId, boss2);
                            currentNodeId = secondNodeId;
                            combatCounter++;
                            phase = Phase.COMBAT;
                        } else if (act == 3 && targetActs >= 4 && allPlayersHaveAllKeys()) {
                            act3BossesDefeated++;
                            act = 4;
                            currentNodeId = "";
                            buildActMap(4);
                            healPartyBetweenActs();
                            phase = Phase.MAP_SELECT;
                            clearVotes();
                        } else {
                            if (act == 3) { act3BossesDefeated++; }
                            phase = Phase.RUN_VICTORY;
                        }
                    } else {
                        enterRewards(finishedNode.kind);
                    }
                }
                break;
            }
            case CLAIM_GOLD: {
                requirePhase(Phase.REWARDS);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.rewardGoldClaimed) { throw new ProtocolException("Gold already claimed or room left"); }
                addGold(p, p.rewardGold);
                p.rewardGoldClaimed = true;
                break;
            }
            case CLAIM_CARD: {
                requirePhase(Phase.REWARDS);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.rewardCardResolved) { throw new ProtocolException("Card reward already resolved"); }
                if (event.intArg < -1 || event.intArg >= p.rewardCardOffers.size()) {
                    throw new ProtocolException("Invalid card reward index: " + event.intArg);
                }
                if (event.intArg >= 0) {
                    String cardId = p.rewardCardOffers.get(event.intArg);
                    addCardToDeck(p, cardId, 0);
                } else if (p.relics.contains("Singing Bowl")) {
                    p.maxHp += 2;
                    p.currentHp += 2;
                }
                p.rewardCardResolved = true;
                break;
            }
            case CLAIM_POTION: {
                requirePhase(Phase.REWARDS);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.rewardPotionResolved || p.rewardPotion.isEmpty()) {
                    throw new ProtocolException("Potion reward unavailable or already resolved");
                }
                if (event.boolArg) {
                    if (p.relics.contains("Sozu")) { throw new ProtocolException("Sozu prevents obtaining potions"); }
                    int emptySlot = p.potions.indexOf("Potion Slot");
                    if (emptySlot < 0) { throw new ProtocolException("No empty potion slot"); }
                    p.potions.set(emptySlot, p.rewardPotion);
                }
                p.rewardPotionResolved = true;
                break;
            }
            case CLAIM_RELIC_REWARD: {
                requirePhase(Phase.REWARDS);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.rewardRelicResolved || p.rewardRelic.isEmpty()) {
                    throw new ProtocolException("Relic reward unavailable or already resolved");
                }
                if (event.boolArg) {
                    int pIdx = new ArrayList<String>(players.keySet()).indexOf(p.id);
                    grantRelic(p, p.rewardRelic, pIdx, 141);
                    if (p.relics.contains("Black Star")) {
                        grantUniqueRelic(p, pIdx, 142);
                    }
                }
                p.rewardRelicResolved = true;
                break;
            }
            case CLAIM_BOSS_RELIC: {
                requirePhase(Phase.BOSS_REWARD);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.bossRelicResolved) { throw new ProtocolException("Boss relic already resolved"); }
                if (event.intArg < -1 || event.intArg >= p.bossRelicOffers.size()) {
                    throw new ProtocolException("Invalid boss relic index: " + event.intArg);
                }
                if (event.intArg >= 0) {
                    String relicId = p.bossRelicOffers.get(event.intArg);
                    int pIdx = new ArrayList<String>(players.keySet()).indexOf(p.id);
                    grantRelic(p, relicId, pIdx, 150);
                }
                p.bossRelicResolved = true;
                break;
            }
            case REST_ACTION: {
                requirePhase(Phase.REST);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.restActionTaken) { throw new ProtocolException("Rest action already taken"); }
                if ("HEAL".equals(event.textArg)) {
                    if (p.relics.contains("Coffee Dripper")) { throw new ProtocolException("Coffee Dripper prevents resting"); }
                    int heal = (int) Math.floor(p.maxHp * 0.30) + (p.relics.contains("Regal Pillow") ? 15 : 0);
                    p.currentHp = Math.min(p.maxHp, p.currentHp + heal);
                } else if ("SMITH".equals(event.textArg)) {
                    if (p.relics.contains("Fusion Hammer")) { throw new ProtocolException("Fusion Hammer prevents smithing"); }
                    DeckCard card = findDeckCard(p, event.textArg2);
                    if (card == null || card.upgrades > 0) {
                        throw new ProtocolException("Invalid card to smith: " + event.textArg2);
                    }
                    card.upgrades++;
                } else if ("RECALL".equals(event.textArg)) {
                    if (p.rubyKey) { throw new ProtocolException("Player already has Ruby Key: " + p.id); }
                    p.rubyKey = true;
                } else if ("TOKE".equals(event.textArg)) {
                    if (!p.relics.contains("Peace Pipe")) { throw new ProtocolException("Peace Pipe required to Toke"); }
                    DeckCard card = findDeckCard(p, event.textArg2);
                    if (card == null) { throw new ProtocolException("Invalid card to toke: " + event.textArg2); }
                    p.masterDeck.remove(card);
                } else if ("DIG".equals(event.textArg)) {
                    if (!p.relics.contains("Shovel")) { throw new ProtocolException("Shovel required to Dig"); }
                    int pIdx = new ArrayList<String>(players.keySet()).indexOf(p.id);
                    grantUniqueRelic(p, pIdx, 160);
                } else {
                    throw new ProtocolException("Unknown rest action: " + event.textArg);
                }
                p.restActionTaken = true;
                break;
            }
            case SHOP_BUY: {
                requirePhase(Phase.SHOP);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || event.intArg < 0 || event.intArg >= p.shopOffers.size()) {
                    throw new ProtocolException("Invalid shop offer index");
                }
                ShopOffer offer = p.shopOffers.get(event.intArg);
                if (offer.sold || p.gold < offer.price) {
                    throw new ProtocolException("Offer sold or insufficient gold");
                }
                if ("CARD".equals(offer.kind)) {
                    p.gold -= offer.price;
                    offer.sold = true;
                    addCardToDeck(p, offer.itemId, 0);
                } else if ("POTION".equals(offer.kind)) {
                    if (p.relics.contains("Sozu")) { throw new ProtocolException("Sozu prevents obtaining potions"); }
                    int emptySlot = p.potions.indexOf("Potion Slot");
                    if (emptySlot < 0) { throw new ProtocolException("No empty potion slot"); }
                    p.gold -= offer.price;
                    offer.sold = true;
                    p.potions.set(emptySlot, offer.itemId);
                } else if ("RELIC".equals(offer.kind)) {
                    p.gold -= offer.price;
                    offer.sold = true;
                    int pIdx = new ArrayList<String>(players.keySet()).indexOf(p.id);
                    grantRelic(p, offer.itemId, pIdx, 170);
                } else {
                    throw new ProtocolException("Unknown shop offer kind: " + offer.kind);
                }
                break;
            }
            case SHOP_REMOVE: {
                requirePhase(Phase.SHOP);
                PlayerProfile p = requirePlayer(event.playerId);
                int cost = shopRemovalCost(p);
                if (p.roomLeft || p.shopRemovalUsed || p.gold < cost) {
                    throw new ProtocolException("Card removal unavailable or insufficient gold");
                }
                DeckCard card = findDeckCard(p, event.textArg);
                if (card == null) { throw new ProtocolException("Card not in masterDeck: " + event.textArg); }
                p.gold -= cost;
                p.masterDeck.remove(card);
                p.shopRemovalUsed = true;
                p.shopRemovalCount++;
                break;
            }
            case CLAIM_TREASURE: {
                requirePhase(Phase.TREASURE);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.treasureClaimed) { throw new ProtocolException("Treasure already claimed"); }
                int pIdx = new ArrayList<String>(players.keySet()).indexOf(p.id);
                if (!p.treasureRelic.isEmpty()) {
                    grantRelic(p, p.treasureRelic, pIdx, 180);
                }
                if (p.relics.contains("Cursed Key")) {
                    List<String> curses = VanillaContentCatalog.CURSE_CARDS;
                    String curse = curses.get(positiveMod(mix(seed, floor, pIdx, 181), curses.size()));
                    p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), curse, 0));
                }
                addGold(p, 35);
                p.treasureClaimed = true;
                break;
            }
            case CLAIM_SAPPHIRE_KEY: {
                requirePhase(Phase.TREASURE);
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.treasureClaimed || p.sapphireKey) {
                    throw new ProtocolException("Sapphire key unavailable or treasure already resolved");
                }
                p.sapphireKey = true;
                addGold(p, 35);
                p.treasureClaimed = true;
                break;
            }
            case EVENT_CHOOSE: {
                if (phase != Phase.EVENT && phase != Phase.NEOW) {
                    throw new ProtocolException("Expected phase EVENT or NEOW but was " + phase);
                }
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft || p.eventResolved) { throw new ProtocolException("Event already resolved"); }
                if (phase == Phase.NEOW) {
                    applyNeowBlessing(p, event.intArg);
                } else {
                    applyVanillaEventChoice(p, event.intArg, event.textArg);
                }
                p.eventResolved = true;
                break;
            }
            case LEAVE_ROOM: {
                if (phase != Phase.NEOW && phase != Phase.REWARDS && phase != Phase.BOSS_REWARD && phase != Phase.REST
                        && phase != Phase.SHOP && phase != Phase.TREASURE && phase != Phase.EVENT) {
                    throw new ProtocolException("Cannot leave room in phase: " + phase);
                }
                PlayerProfile p = requirePlayer(event.playerId);
                if (p.roomLeft) { throw new ProtocolException("Player already left room: " + p.id); }
                if (phase == Phase.REST && !p.restActionTaken) { throw new ProtocolException("Must take rest action before leaving"); }
                if ((phase == Phase.EVENT || phase == Phase.NEOW) && !p.eventResolved) { throw new ProtocolException("Must resolve event before leaving"); }
                if (phase == Phase.BOSS_REWARD && !p.bossRelicResolved) { throw new ProtocolException("Must claim or skip boss relic before leaving"); }
                p.roomLeft = true;
                if (allLeftRoom()) {
                    if (phase == Phase.BOSS_REWARD) {
                        act++;
                        currentNodeId = "";
                        buildActMap(act);
                        healPartyBetweenActs();
                    }
                    phase = Phase.MAP_SELECT;
                    clearVotes();
                }
                break;
            }
            default:
                throw new ProtocolException("Unknown run event kind");
        }

        journal.put(event.sequence, encoded);
        acceptedSequence = event.sequence;
        return true;
    }

    private void healPartyBetweenActs() {
        for (PlayerProfile prof : players.values()) {
            if (ascensionLevel >= 5) {
                int missing = Math.max(0, prof.maxHp - prof.currentHp);
                prof.currentHp = Math.min(prof.maxHp, prof.currentHp + (int) Math.round(missing * 0.75));
            } else {
                prof.currentHp = prof.maxHp;
            }
        }
    }

    private static boolean isEnergyBossRelic(String relicId) {
        return VanillaContentCatalog.isPermanentEnergyBossRelic(relicId);
    }

    public synchronized int shopRemovalCost(PlayerProfile p) {
        if (p.relics.contains("Smiling Mask")) {
            return p.relics.contains("Membership Card") ? 25 : 50;
        }
        int base = mapMode == MapMode.VANILLA_15 ? (SHOP_REMOVE_COST + 25 * p.shopRemovalCount) : SHOP_REMOVE_COST;
        int scaled = ascensionLevel >= 16 ? (int) Math.round(base * 1.10) : base;
        return p.relics.contains("Membership Card") ? Math.max(1, scaled / 2) : scaled;
    }

    private int scaleShopPrice(PlayerProfile p, int base) {
        int scaled = ascensionLevel >= 16 ? (int) Math.round(base * 1.10) : base;
        return p.relics.contains("Membership Card") ? Math.max(1, scaled / 2) : scaled;
    }

    private void addGold(PlayerProfile p, int amount) {
        if (amount <= 0 || p.relics.contains("Ectoplasm")) { return; }
        p.gold += amount;
    }

    private void applyDeckSnapshot(PlayerProfile p, List<String> entries) {
        List<DeckCard> updated = new ArrayList<DeckCard>();
        for (String line : entries) {
            String[] parts = line.split("\\|", -1);
            if (parts.length < 3 || parts.length > 4) {
                throw new ProtocolException("Malformed deck snapshot entry: " + line);
            }
            int upg = Integer.parseInt(parts[2]);
            int misc = parts.length == 4 ? Integer.parseInt(parts[3]) : 0;
            updated.add(new DeckCard(parts[0], parts[1], upg, misc));
        }
        p.masterDeck.clear();
        p.masterDeck.addAll(updated);
    }

    private String pickSecondAct3Boss(String firstEncounter) {
        String[] all = {"act3-boss-donudeca", "act3-boss-timeeater", "act3-boss-awakened"};
        List<String> remaining = new ArrayList<String>();
        for (String b : all) {
            if (!b.equals(firstEncounter)) { remaining.add(b); }
        }
        return remaining.get(positiveMod(mix(seed, 3, 20, 77), remaining.size()));
    }

    private void applyNeowBlessing(PlayerProfile p, int opt) {
        if (opt < 0 || opt > 3) { throw new ProtocolException("Invalid Neow option: " + opt); }
        int pIdx = new ArrayList<String>(players.keySet()).indexOf(p.id);
        if (opt == 0) {
            p.maxHp += 8;
            p.currentHp = Math.min(p.maxHp, p.currentHp + 8);
        } else if (opt == 1) {
            addGold(p, 100);
        } else if (opt == 2) {
            grantUniqueRelic(p, pIdx, 101);
        } else {
            if (!p.relics.isEmpty()) { p.relics.remove(0); }
            List<String> bossPool = VanillaContentCatalog.bossRelicsForClass(p.characterClass);
            List<String> swapPool = new ArrayList<String>();
            for (String br : bossPool) {
                if (!"Black Blood".equals(br) && !"Ring of the Serpent".equals(br)
                        && !"FrozenCore".equals(br) && !"HolyWater".equals(br)) {
                    swapPool.add(br);
                }
            }
            String chosen = swapPool.get(positiveMod(mix(seed, 0, pIdx, 102), swapPool.size()));
            grantRelic(p, chosen, pIdx, 103);
        }
    }

    private void addCardToDeck(PlayerProfile p, String cardId, int baseUpgrades) {
        int upg = baseUpgrades;
        if (upg == 0) {
            String type = VanillaContentCatalog.cardType(cardId);
            if ("ATTACK".equals(type) && p.relics.contains("Molten Egg 2")) { upg = 1; }
            else if ("SKILL".equals(type) && p.relics.contains("Toxic Egg 2")) { upg = 1; }
            else if ("POWER".equals(type) && p.relics.contains("Frozen Egg 2")) { upg = 1; }
        }
        p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), cardId, upg));
    }

    private void addRandomPotion(PlayerProfile p, int pIdx, int salt) {
        if (p.relics.contains("Sozu")) { return; }
        int slot = p.potions.indexOf("Potion Slot");
        if (slot < 0) { return; }
        List<String> pots = VanillaContentCatalog.potionsForClass(p.characterClass);
        p.potions.set(slot, pots.get(positiveMod(mix(seed, floor, pIdx, salt), pots.size())));
    }

    private void removeDeckCardOrFirst(PlayerProfile p, String targetId) {
        if (p.masterDeck.isEmpty()) { return; }
        if (targetId != null && !targetId.isEmpty()) {
            DeckCard c = findDeckCard(p, targetId);
            if (c == null) { throw new ProtocolException("Event target card not in deck: " + targetId); }
            p.masterDeck.remove(c);
        } else {
            p.masterDeck.remove(0);
        }
    }

    private void upgradeDeckCardOrFirst(PlayerProfile p, String targetId) {
        if (targetId != null && !targetId.isEmpty()) {
            DeckCard c = findDeckCard(p, targetId);
            if (c == null || c.upgrades > 0) { throw new ProtocolException("Invalid event card to upgrade: " + targetId); }
            c.upgrades++;
        } else {
            upgradeUpTo(p, 1);
        }
    }

    private void transformDeckCardOrFirst(PlayerProfile p, String targetId, int pIdx, int salt) {
        if (p.masterDeck.isEmpty()) { return; }
        List<String> pool = VanillaContentCatalog.cardsForClass(p.characterClass);
        int idx = 0;
        if (targetId != null && !targetId.isEmpty()) {
            idx = -1;
            for (int i = 0; i < p.masterDeck.size(); i++) {
                if (p.masterDeck.get(i).stableId.equals(targetId)) { idx = i; break; }
            }
            if (idx < 0) { throw new ProtocolException("Event target card not in deck: " + targetId); }
        }
        String repl = pool.get(positiveMod(mix(seed, floor, pIdx, salt), pool.size()));
        int upg = 0;
        String type = VanillaContentCatalog.cardType(repl);
        if (("ATTACK".equals(type) && p.relics.contains("Molten Egg 2"))
                || ("SKILL".equals(type) && p.relics.contains("Toxic Egg 2"))
                || ("POWER".equals(type) && p.relics.contains("Frozen Egg 2"))) {
            upg = 1;
        }
        p.masterDeck.set(idx, new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), repl, upg));
    }

    private void duplicateDeckCardOrBest(PlayerProfile p, String targetId) {
        if (p.masterDeck.isEmpty()) { return; }
        DeckCard src = null;
        if (targetId != null && !targetId.isEmpty()) {
            src = findDeckCard(p, targetId);
            if (src == null) { throw new ProtocolException("Event target card not in deck: " + targetId); }
        } else {
            src = p.masterDeck.get(0);
            for (DeckCard dc : p.masterDeck) { if (dc.upgrades > 0) { src = dc; break; } }
        }
        p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), src.cardId, src.upgrades, src.misc));
    }

    private void applyVanillaEventChoice(PlayerProfile p, int opt, String targetCardId) {
        if (opt < 0 || opt > 2) { throw new ProtocolException("Invalid event option: " + opt); }
        String evId = p.currentEventId;
        if (mapMode != MapMode.VANILLA_15 || VanillaContentCatalog.eventById(evId) == null) {
            if (opt == 0) { p.currentHp = Math.min(p.maxHp, p.currentHp + 15); }
            else if (opt == 1) { addGold(p, 50); }
            else { upgradeDeckCardOrFirst(p, targetCardId); }
            return;
        }
        int pIdx = new ArrayList<String>(players.keySet()).indexOf(p.id);
        if ("big-fish".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.min(p.maxHp, p.currentHp + Math.max(1, p.maxHp / 3)); }
            else if (opt == 1) { p.maxHp += 5; p.currentHp += 5; }
            else { grantUniqueRelic(p, pIdx, 61); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Regret", 0)); }
        } else if ("world-of-goop".equals(evId)) {
            if (opt == 0) { addGold(p, 75); p.currentHp = Math.max(1, p.currentHp - 11); }
            else if (opt == 2) { p.currentHp = Math.min(p.maxHp, p.currentHp + 6); }
        } else if ("shining-light".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - Math.max(1, p.maxHp / 5)); upgradeUpTo(p, 2); }
            else if (opt == 1) { addGold(p, 25); }
            else { p.currentHp = Math.min(p.maxHp, p.currentHp + 10); }
        } else if ("cleric".equals(evId)) {
            if (opt == 0 && p.gold >= 35) { p.gold -= 35; p.currentHp = Math.min(p.maxHp, p.currentHp + Math.max(1, p.maxHp / 4)); }
            else if (opt == 1 && p.gold >= 50 && !p.masterDeck.isEmpty()) { p.gold -= 50; removeDeckCardOrFirst(p, targetCardId); }
        } else if ("wing-statue".equals(evId) || "golden-wing".equals(evId)) {
            if (opt == 0 && !p.masterDeck.isEmpty()) { p.currentHp = Math.max(1, p.currentHp - 7); removeDeckCardOrFirst(p, targetCardId); }
            else if (opt == 1) { addGold(p, "golden-wing".equals(evId) ? 70 : 60); }
        } else if ("golden-idol".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - Math.max(1, p.maxHp / 5)); addGold(p, 100); grantRelic(p, "Golden Idol", pIdx, 67); }
            else if (opt == 1) { p.maxHp = Math.max(10, p.maxHp - Math.max(1, p.maxHp / 10)); p.currentHp = Math.min(p.currentHp, p.maxHp); grantRelic(p, "Golden Idol", pIdx, 67); }
        } else if ("scrap-ooze".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - 8); grantUniqueRelic(p, pIdx, 69); }
            else if (opt == 1) { p.currentHp = Math.max(1, p.currentHp - 3); addGold(p, 45); }
        } else if ("living-wall".equals(evId)) {
            if (opt == 0 && !p.masterDeck.isEmpty()) { removeDeckCardOrFirst(p, targetCardId); }
            else if (opt == 1) { transformDeckCardOrFirst(p, targetCardId, pIdx, 70); }
            else { upgradeDeckCardOrFirst(p, targetCardId); }
        } else if ("sssserpent".equals(evId)) {
            if (opt == 0) { addGold(p, 175); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Doubt", 0)); }
            else if (opt == 2) { addGold(p, 55); }
        } else if ("dead-adventurer".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - 12); addGold(p, 30); grantUniqueRelic(p, pIdx, 71); }
            else if (opt == 1) { addGold(p, 35); }
        } else if ("mushrooms".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - 14); addGold(p, 30); grantUniqueRelic(p, pIdx, 72); }
            else if (opt == 1) { p.currentHp = Math.min(p.maxHp, p.currentHp + Math.max(1, p.maxHp / 4)); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Parasite", 0)); }
        } else if ("ancient-writing".equals(evId)) {
            if (opt == 0 && !p.masterDeck.isEmpty()) { removeDeckCardOrFirst(p, targetCardId); }
            else if (opt == 1) {
                for (DeckCard dc : p.masterDeck) {
                    if (dc.upgrades == 0 && (dc.cardId.startsWith("Strike_") || dc.cardId.startsWith("Defend_"))) { dc.upgrades++; }
                }
            }
        } else if ("cursed-tome".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - 16); grantUniqueRelic(p, pIdx, 62); }
            else if (opt == 1) { p.currentHp = Math.max(1, p.currentHp - 5); addGold(p, 65); }
        } else if ("forgotten-altar".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - Math.max(1, p.maxHp / 4)); p.maxHp += 5; p.currentHp += 5; grantUniqueRelic(p, pIdx, 63); }
            else if (opt == 1) { addGold(p, 90); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Decay", 0)); }
        } else if ("the-library".equals(evId)) {
            if (opt == 0) {
                List<String> pool = VanillaContentCatalog.cardsForClass(p.characterClass);
                addCardToDeck(p, pool.get(positiveMod(mix(seed, floor, pIdx, 73), pool.size())), 1);
            } else if (opt == 1) { p.currentHp = Math.min(p.maxHp, p.currentHp + Math.max(1, p.maxHp / 3)); }
            else { upgradeDeckCardOrFirst(p, targetCardId); }
        } else if ("the-mausoleum".equals(evId)) {
            if (opt == 0) { grantUniqueRelic(p, pIdx, 74); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Writhe", 0)); }
            else if (opt == 2) { p.currentHp = Math.min(p.maxHp, p.currentHp + 10); }
        } else if ("the-joust".equals(evId)) {
            if (opt == 0 && p.gold >= 50) { p.gold -= 50; if (positiveMod(mix(seed, floor, pIdx, 75), 10) < 3) { addGold(p, 250); } }
            else if (opt == 1 && p.gold >= 50) { p.gold -= 50; if (positiveMod(mix(seed, floor, pIdx, 75), 10) >= 3) { addGold(p, 100); } }
        } else if ("vampires".equals(evId)) {
            if (opt == 0) {
                p.maxHp = Math.max(10, (int) Math.round(p.maxHp * 0.70));
                p.currentHp = Math.min(p.currentHp, p.maxHp);
                for (int i = p.masterDeck.size() - 1; i >= 0; i--) {
                    if (p.masterDeck.get(i).cardId.startsWith("Strike_")) { p.masterDeck.remove(i); }
                }
                for (int k = 0; k < 5; k++) { addCardToDeck(p, "Bite", 0); }
            } else if (opt == 2) { p.currentHp = Math.min(p.maxHp, p.currentHp + 15); }
        } else if ("council-of-ghosts".equals(evId)) {
            if (opt == 0) {
                p.maxHp = Math.max(10, p.maxHp / 2);
                p.currentHp = Math.min(p.currentHp, p.maxHp);
                int count = ascensionLevel >= 15 ? 3 : 5;
                for (int k = 0; k < count; k++) { addCardToDeck(p, "Ghostly", 0); }
            } else if (opt == 2) { p.currentHp = Math.max(1, p.currentHp - 10); addCardToDeck(p, "Ghostly", 0); }
        } else if ("masked-bandits".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - 15); addGold(p, 50); grantUniqueRelic(p, pIdx, 76); }
            else if (opt == 1) { p.gold = 0; }
            else { p.currentHp = Math.max(1, p.currentHp - 6); }
        } else if ("augmenter".equals(evId)) {
            if (opt == 0) { addCardToDeck(p, "J.A.X.", 0); }
            else if (opt == 1) { transformBasicCards(p, 2, false, pIdx, 77); }
            else { grantRelic(p, "MutagenicStrength", pIdx, 78); }
        } else if ("old-beggar".equals(evId)) {
            if (opt == 0 && p.gold >= 75 && !p.masterDeck.isEmpty()) { p.gold -= 75; removeDeckCardOrFirst(p, targetCardId); }
            else if (opt == 1 && p.gold >= 35) { p.gold -= 35; p.currentHp = Math.min(p.maxHp, p.currentHp + 20); }
        } else if ("pleading-vagrant".equals(evId)) {
            if (opt == 0 && p.gold >= 85) { p.gold -= 85; grantUniqueRelic(p, pIdx, 79); }
            else if (opt == 1) { grantUniqueRelic(p, pIdx, 80); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Shame", 0)); }
        } else if ("mind-bloom".equals(evId)) {
            if (opt == 0) { addGold(p, 250); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Normality", 0)); }
            else if (opt == 1) { p.currentHp = Math.max(1, p.currentHp - 15); upgradeUpTo(p, 3); }
            else { p.currentHp = p.maxHp; }
        } else if ("sensory-stone".equals(evId)) {
            List<String> cl = VanillaContentCatalog.COLORLESS_CARDS;
            int count = opt == 0 ? 1 : opt == 1 ? 2 : 3;
            if (opt == 1) { p.currentHp = Math.max(1, p.currentHp - 5); }
            else if (opt == 2) { p.currentHp = Math.max(1, p.currentHp - 10); }
            for (int k = 0; k < count; k++) {
                addCardToDeck(p, cl.get(positiveMod(mix(seed, floor, pIdx, 64 + k), cl.size())), 0);
            }
        } else if ("falling".equals(evId)) {
            if (opt == 0 && !p.masterDeck.isEmpty()) { removeDeckCardOrFirst(p, targetCardId); }
            else if (opt == 1) { p.currentHp = Math.max(1, p.currentHp - 12); }
            else { p.currentHp = Math.max(1, p.currentHp - 10); upgradeDeckCardOrFirst(p, targetCardId); }
        } else if ("winding-halls".equals(evId)) {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - Math.max(1, p.maxHp / 8)); addCardToDeck(p, "Madness", 0); addCardToDeck(p, "Madness", 0); }
            else if (opt == 1) { p.currentHp = Math.min(p.maxHp, p.currentHp + Math.max(1, p.maxHp / 4)); p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "Writhe", 0)); }
            else { p.maxHp = Math.max(10, p.maxHp - Math.max(1, p.maxHp / 20)); p.currentHp = Math.min(p.currentHp, p.maxHp); }
        } else if ("moai-head".equals(evId)) {
            if (opt == 0) { p.maxHp = Math.max(10, (int) Math.round(p.maxHp * 0.82)); p.currentHp = p.maxHp; }
            else if (opt == 1 && p.relics.contains("Golden Idol")) { p.relics.remove("Golden Idol"); addGold(p, 333); }
        } else if ("tomb-red-mask".equals(evId)) {
            if (opt == 0) { p.gold = 0; grantUniqueRelic(p, pIdx, 81); }
            else if (opt == 1) { addGold(p, 222); }
        } else if ("the-nest".equals(evId)) {
            if (opt == 0) { addGold(p, 99); }
            else if (opt == 1) { p.currentHp = Math.max(1, p.currentHp - 6); addCardToDeck(p, "RitualDagger", 0); }
        } else if ("bonfire-spirits".equals(evId)) {
            if (opt == 0 && !p.masterDeck.isEmpty()) { removeDeckCardOrFirst(p, targetCardId); p.maxHp += 5; p.currentHp = Math.min(p.maxHp, p.currentHp + 25); }
            else if (opt == 1) { p.currentHp = Math.min(p.maxHp, p.currentHp + 12); }
        } else if ("duplicator".equals(evId)) {
            if (opt == 0 && !p.masterDeck.isEmpty()) { duplicateDeckCardOrBest(p, targetCardId); }
            else if (opt == 1) { upgradeDeckCardOrFirst(p, targetCardId); }
        } else if ("the-lab".equals(evId)) {
            if (opt == 0) { addRandomPotion(p, pIdx, 82); addRandomPotion(p, pIdx, 83); }
            else if (opt == 1) { addGold(p, 45); }
        } else if ("designer-in-spire".equals(evId)) {
            if (opt == 0 && p.gold >= 40) { p.gold -= 40; upgradeDeckCardOrFirst(p, targetCardId); }
            else if (opt == 1 && p.gold >= 75 && !p.masterDeck.isEmpty()) { p.gold -= 75; removeDeckCardOrFirst(p, targetCardId); }
            else if (opt == 2) { p.currentHp = Math.max(1, p.currentHp - 3); }
        } else {
            if (opt == 0) { p.currentHp = Math.max(1, p.currentHp - 14); addGold(p, 50); grantUniqueRelic(p, pIdx, 68); }
            else if (opt == 1) { p.currentHp = Math.min(p.maxHp, p.currentHp + 12); }
        }
    }

    private void upgradeUpTo(PlayerProfile p, int count) {
        int done = 0;
        for (DeckCard dc : p.masterDeck) {
            if (dc.upgrades == 0 && done < count) { dc.upgrades++; done++; }
        }
    }

    private void grantUniqueRelic(PlayerProfile p, int pIdx, int salt) {
        List<String> pool = VanillaContentCatalog.relicsForClass(p.characterClass);
        int start = positiveMod(mix(seed, floor, pIdx, salt), pool.size());
        for (int k = 0; k < pool.size(); k++) {
            String cand = pool.get((start + k) % pool.size());
            if (!p.relics.contains(cand)) { grantRelic(p, cand, pIdx, salt + 1); return; }
        }
    }

    private void grantRelic(PlayerProfile p, String relicId, int pIdx, int salt) {
        if (relicId == null || relicId.isEmpty() || p.relics.contains(relicId)) { return; }
        if ("Black Blood".equals(relicId)) { p.relics.remove("Burning Blood"); }
        else if ("Ring of the Serpent".equals(relicId)) { p.relics.remove("Ring of the Snake"); }
        else if ("FrozenCore".equals(relicId)) { p.relics.remove("Cracked Core"); }
        else if ("HolyWater".equals(relicId)) { p.relics.remove("PureWater"); }
        p.relics.add(relicId);
        if (isEnergyBossRelic(relicId)) {
            p.energyMaster++;
        } else if ("Strawberry".equals(relicId)) {
            p.maxHp += 7; p.currentHp += 7;
        } else if ("Pear".equals(relicId)) {
            p.maxHp += 10; p.currentHp += 10;
        } else if ("Mango".equals(relicId)) {
            p.maxHp += 14; p.currentHp += 14;
        } else if ("Lee's Waffle".equals(relicId)) {
            p.maxHp += 7; p.currentHp = p.maxHp;
        } else if ("Old Coin".equals(relicId)) {
            addGold(p, 300);
        } else if ("Potion Belt".equals(relicId)) {
            p.potionSlots += 2;
            p.potions.add("Potion Slot");
            p.potions.add("Potion Slot");
        } else if ("Tiny House".equals(relicId)) {
            p.maxHp += 5; p.currentHp += 5;
            addGold(p, 50);
            upgradeUpTo(p, 1);
            List<String> cards = VanillaContentCatalog.cardsForClass(p.characterClass);
            String c = cards.get(positiveMod(mix(seed, floor, pIdx, salt + 11), cards.size()));
            addCardToDeck(p, c, 0);
            addRandomPotion(p, pIdx, salt + 12);
        } else if ("Empty Cage".equals(relicId)) {
            removeBasicCards(p, 2);
        } else if ("Astrolabe".equals(relicId)) {
            transformBasicCards(p, 3, true, pIdx, salt + 20);
        } else if ("Pandora's Box".equals(relicId)) {
            transformBasicCards(p, 99, false, pIdx, salt + 30);
        } else if ("Calling Bell".equals(relicId)) {
            p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "CurseOfTheBell", 0));
            for (int k = 0; k < 3; k++) {
                grantUniqueRelic(p, pIdx, salt + 40 + k * 3);
            }
        }
    }

    private void removeBasicCards(PlayerProfile p, int count) {
        int removed = 0;
        for (int i = p.masterDeck.size() - 1; i >= 0 && removed < count; i--) {
            String cid = p.masterDeck.get(i).cardId;
            if (cid.startsWith("Strike_") || cid.startsWith("Defend_")) {
                p.masterDeck.remove(i);
                removed++;
            }
        }
        while (removed < count && !p.masterDeck.isEmpty()) {
            p.masterDeck.remove(0);
            removed++;
        }
    }

    private void transformBasicCards(PlayerProfile p, int maxCount, boolean upgraded, int pIdx, int salt) {
        List<String> pool = VanillaContentCatalog.cardsForClass(p.characterClass);
        int transformed = 0;
        for (int i = 0; i < p.masterDeck.size() && transformed < maxCount; i++) {
            String cid = p.masterDeck.get(i).cardId;
            if (cid.startsWith("Strike_") || cid.startsWith("Defend_")) {
                String repl = pool.get(positiveMod(mix(seed, floor, pIdx, salt + transformed), pool.size()));
                p.masterDeck.set(i, new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), repl, upgraded ? 1 : 0));
                transformed++;
            }
        }
    }

    private void enterRoom(MapNode node) {
        resetRoomState();
        switch (node.kind) {
            case MONSTER:
            case ELITE:
            case BOSS:
                combatCounter++;
                phase = Phase.COMBAT;
                break;
            case REST:
                for (PlayerProfile p : players.values()) {
                    if (p.relics.contains("Eternal Feather")) {
                        int heal = 3 * (p.masterDeck.size() / 5);
                        p.currentHp = Math.min(p.maxHp, p.currentHp + heal);
                    }
                }
                phase = Phase.REST;
                break;
            case SHOP:
                for (PlayerProfile p : players.values()) {
                    if (p.relics.contains("MealTicket")) {
                        p.currentHp = Math.min(p.maxHp, p.currentHp + 15);
                    }
                }
                populateShopOffers();
                phase = Phase.SHOP;
                break;
            case TREASURE:
                populateTreasureOffers();
                phase = Phase.TREASURE;
                break;
            case EVENT:
                for (PlayerProfile p : players.values()) { p.currentEventId = node.encounterId; }
                phase = Phase.EVENT;
                break;
            default:
                throw new IllegalStateException("Unhandled room kind: " + node.kind);
        }
    }

    private void enterRewards(RoomKind combatKind) {
        resetRoomState();
        phase = Phase.REWARDS;
        int baseGold = combatKind == RoomKind.ELITE ? 30 : 18;
        int pIdx = 0;
        for (PlayerProfile p : players.values()) {
            int rawGold = baseGold + positiveMod(mix(seed, floor, pIdx, 1), 7);
            p.rewardGold = p.relics.contains("Golden Idol") ? (int) Math.round(rawGold * 1.25) : rawGold;
            List<String> pool = rewardPoolFor(p.characterClass);
            int start = positiveMod(mix(seed, floor, pIdx, 2), pool.size());
            int step = pool.size() > 10 ? 7 : 2;
            int cardChoices = 3 + (p.relics.contains("Question Card") ? 1 : 0) - (p.relics.contains("Busted Crown") ? 2 : 0);
            cardChoices = Math.max(1, cardChoices);
            for (int k = 0; k < cardChoices; k++) {
                p.rewardCardOffers.add(pool.get((start + k * step) % pool.size()));
            }
            if (mapMode == MapMode.VANILLA_15) {
                if (!p.relics.contains("Sozu") && positiveMod(mix(seed, floor, pIdx, 3), 100) < 45) {
                    List<String> pots = VanillaContentCatalog.potionsForClass(p.characterClass);
                    p.rewardPotion = pots.get(positiveMod(mix(seed, floor, pIdx, 4), pots.size()));
                }
                if (combatKind == RoomKind.ELITE) {
                    List<String> rels = VanillaContentCatalog.relicsForClass(p.characterClass);
                    int rStart = positiveMod(mix(seed, floor, pIdx, 5), rels.size());
                    for (int k = 0; k < rels.size(); k++) {
                        String cand = rels.get((rStart + k) % rels.size());
                        if (!p.relics.contains(cand)) { p.rewardRelic = cand; break; }
                    }
                }
            }
            pIdx++;
        }
    }

    private void enterBossReward() {
        resetRoomState();
        phase = Phase.BOSS_REWARD;
        int pIdx = 0;
        for (PlayerProfile p : players.values()) {
            List<String> bossPool = mapMode == MapMode.VANILLA_15
                    ? VanillaContentCatalog.bossRelicsForClass(p.characterClass)
                    : Arrays.asList("Cursed Key", "Busted Crown", "Runic Pyramid", "SacredBark", "Philosopher's Stone", "SlaversCollar");
            int start = positiveMod(mix(seed, act, pIdx, 50), bossPool.size());
            int picked = 0;
            for (int k = 0; k < bossPool.size() && picked < 3; k++) {
                String cand = bossPool.get((start + k) % bossPool.size());
                if (!p.relics.contains(cand)) {
                    p.bossRelicOffers.add(cand);
                    picked++;
                }
            }
            pIdx++;
        }
    }

    private void populateShopOffers() {
        int pIdx = 0;
        for (PlayerProfile p : players.values()) {
            if (mapMode == MapMode.VANILLA_15) {
                // Authentic STS1 Merchant: 2 Attacks + 2 Skills + 1 Power (1 random card 50% OFF!) + 2 Colorless + 3 Potions + 3 Relics
                List<String> attacks = VanillaContentCatalog.cardsForClassByType(p.characterClass, "ATTACK");
                List<String> skills = VanillaContentCatalog.cardsForClassByType(p.characterClass, "SKILL");
                List<String> powers = VanillaContentCatalog.cardsForClassByType(p.characterClass, "POWER");
                int saleIdx = positiveMod(mix(seed, floor, pIdx, 19), 5);
                int aStart = positiveMod(mix(seed, floor, pIdx, 10), attacks.size());
                int sStart = positiveMod(mix(seed, floor, pIdx, 11), skills.size());
                int pwStart = positiveMod(mix(seed, floor, pIdx, 15), powers.size());
                String[] classCards = {
                        attacks.get(aStart), attacks.get((aStart + 3) % attacks.size()),
                        skills.get(sStart), skills.get((sStart + 3) % skills.size()),
                        powers.get(pwStart)
                };
                int[] classPrices = {50, 75, 50, 75, 110};
                for (int k = 0; k < 5; k++) {
                    int price = scaleShopPrice(p, classPrices[k]);
                    if (k == saleIdx) { price = Math.max(1, price / 2); }
                    p.shopOffers.add(new ShopOffer("CARD", classCards[k], price));
                }
                List<String> colorless = VanillaContentCatalog.COLORLESS_CARDS;
                int cStart = positiveMod(mix(seed, floor, pIdx, 12), colorless.size());
                p.shopOffers.add(new ShopOffer("CARD", colorless.get(cStart), scaleShopPrice(p, 75)));
                p.shopOffers.add(new ShopOffer("CARD", colorless.get((cStart + 7) % colorless.size()), scaleShopPrice(p, 135)));
                List<String> pots = VanillaContentCatalog.potionsForClass(p.characterClass);
                int pStart = positiveMod(mix(seed, floor, pIdx, 13), pots.size());
                for (int k = 0; k < 3; k++) {
                    p.shopOffers.add(new ShopOffer("POTION", pots.get((pStart + k * 3) % pots.size()), scaleShopPrice(p, 50 + k * 15)));
                }
                List<String> rels = VanillaContentCatalog.relicsForClass(p.characterClass);
                int rStart = positiveMod(mix(seed, floor, pIdx, 14), rels.size());
                int rAdded = 0;
                for (int k = 0; k < rels.size() && rAdded < 3; k++) {
                    String cand = rels.get((rStart + k * 3) % rels.size());
                    if (!p.relics.contains(cand)) {
                        p.shopOffers.add(new ShopOffer("RELIC", cand, scaleShopPrice(p, 150 + rAdded * 45)));
                        rAdded++;
                    }
                }
            } else {
                String[] potions = {"Fire Potion", "Block Potion", "Strength Potion", "Energy Potion"};
                List<String> pool = rewardPoolFor(p.characterClass);
                int start = positiveMod(mix(seed, floor, pIdx, 10), pool.size());
                p.shopOffers.add(new ShopOffer("CARD", pool.get(start), scaleShopPrice(p, 50)));
                p.shopOffers.add(new ShopOffer("CARD", pool.get((start + 3) % pool.size()), scaleShopPrice(p, 65)));
                p.shopOffers.add(new ShopOffer("POTION", potions[positiveMod(mix(seed, floor, pIdx, 11), potions.length)], scaleShopPrice(p, 50)));
            }
            pIdx++;
        }
    }

    private void populateTreasureOffers() {
        int pIdx = 0;
        for (PlayerProfile p : players.values()) {
            if (mapMode == MapMode.VANILLA_15) {
                List<String> rels = VanillaContentCatalog.relicsForClass(p.characterClass);
                int start = (int) Math.abs(mix(seed, floor, pIdx, 20) % rels.size());
                p.treasureRelic = rels.get(start);
                for (int k = 0; k < rels.size(); k++) {
                    String cand = rels.get((start + k) % rels.size());
                    if (!p.relics.contains(cand)) { p.treasureRelic = cand; break; }
                }
            } else {
                String[] relics = {"Vajra", "Anchor", "Lantern", "Oddly Smooth Stone"};
                int idx = (int) Math.abs(mix(seed, floor, pIdx, 20) % relics.length);
                p.treasureRelic = relics[idx];
            }
            pIdx++;
        }
    }

    private void resetRoomState() {
        for (PlayerProfile p : players.values()) {
            p.roomLeft = false;
            p.rewardGold = 0;
            p.rewardGoldClaimed = false;
            p.rewardCardOffers.clear();
            p.rewardCardResolved = false;
            p.rewardPotion = "";
            p.rewardPotionResolved = false;
            p.rewardRelic = "";
            p.rewardRelicResolved = false;
            p.bossRelicOffers.clear();
            p.bossRelicResolved = false;
            p.restActionTaken = false;
            p.shopOffers.clear();
            p.shopRemovalUsed = false;
            p.treasureRelic = "";
            p.treasureClaimed = false;
            p.currentEventId = "";
            p.eventResolved = false;
        }
    }

    private void clearVotes() {
        for (PlayerProfile p : players.values()) { p.votedNodeId = ""; }
    }

    private void initializeStarterProfile(PlayerProfile p) {
        p.masterDeck.clear();
        p.relics.clear();
        p.potions.clear();
        p.nextDeckSeq = 0;
        p.gold = 99;
        p.energyMaster = 3;
        p.potionSlots = ascensionLevel >= 11 ? 2 : 3;
        p.shopRemovalCount = 0;
        p.rubyKey = false;
        p.sapphireKey = false;
        p.emeraldKey = false;
        for (int i = 0; i < p.potionSlots; i++) { p.potions.add("Potion Slot"); }
        List<String> starter;
        if ("IRONCLAD".equals(p.characterClass)) {
            p.maxHp = ascensionLevel >= 14 ? 75 : 80;
            p.relics.add("Burning Blood");
            starter = Arrays.asList("Strike_R", "Strike_R", "Strike_R", "Strike_R", "Strike_R",
                    "Defend_R", "Defend_R", "Defend_R", "Defend_R", "Bash");
        } else if ("THE_SILENT".equals(p.characterClass)) {
            p.maxHp = ascensionLevel >= 14 ? 66 : 70;
            p.relics.add("Ring of the Snake");
            starter = Arrays.asList("Strike_G", "Strike_G", "Strike_G", "Strike_G", "Strike_G",
                    "Defend_G", "Defend_G", "Defend_G", "Defend_G", "Defend_G", "Survivor", "Neutralize");
        } else if ("DEFECT".equals(p.characterClass)) {
            p.maxHp = ascensionLevel >= 14 ? 71 : 75;
            p.relics.add("Cracked Core");
            starter = Arrays.asList("Strike_B", "Strike_B", "Strike_B", "Strike_B",
                    "Defend_B", "Defend_B", "Defend_B", "Defend_B", "Zap", "Dualcast");
        } else {
            p.maxHp = ascensionLevel >= 14 ? 68 : 72;
            p.relics.add("PureWater");
            starter = Arrays.asList("Strike_P", "Strike_P", "Strike_P", "Strike_P",
                    "Defend_P", "Defend_P", "Defend_P", "Defend_P", "Eruption", "Vigilance");
        }
        p.currentHp = ascensionLevel >= 6 ? (int) Math.round(p.maxHp * 0.90) : p.maxHp;
        for (String cardId : starter) {
            p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), cardId, 0));
        }
        if (ascensionLevel >= 10) {
            p.masterDeck.add(new DeckCard(p.id + "/deck/" + (p.nextDeckSeq++), "AscendersBane", 0));
        }
    }

    private List<String> rewardPoolFor(String clazz) {
        if (mapMode == MapMode.VANILLA_15) {
            return VanillaContentCatalog.cardsForClass(clazz);
        }
        if ("IRONCLAD".equals(clazz)) {
            return Arrays.asList("Cleave", "Pommel Strike", "Shrug It Off", "Inflame", "Twin Strike", "Anger", "Iron Wave", "Headbutt");
        }
        if ("THE_SILENT".equals(clazz)) {
            return Arrays.asList("Acrobatics", "Blade Dance", "Deadly Poison", "Footwork", "Backflip", "Dagger Throw", "Quick Slash", "Prepared");
        }
        if ("DEFECT".equals(clazz)) {
            return Arrays.asList("Ball Lightning", "Cold Snap", "Leap", "Coolheaded", "Compile Driver", "Defragment", "Sweeping Beam", "Hologram");
        }
        return Arrays.asList("EmptyFist", "EmptyBody", "BowlingBash", "CutThroughFate", "ThirdEye", "Protect", "SashWhip");
    }

    private static boolean isVanillaClass(String clazz) {
        return "IRONCLAD".equals(clazz) || "THE_SILENT".equals(clazz) || "DEFECT".equals(clazz) || "WATCHER".equals(clazz);
    }

    private static long mix(long seed, int a, int b, int c) {
        long h = seed ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0xBF58476D1CE4E5B9L) ^ (c * 0x94D049BB133111EBL);
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static int positiveMod(long value, int mod) {
        return (int) ((value & 0x7fffffffffffffffL) % mod);
    }

    /** Exports a checksum-protected multiplayer save snapshot at a clean MAP_SELECT boundary. */
    public synchronized byte[] exportSave() {
        if (phase != Phase.MAP_SELECT) {
            throw new IllegalStateException("Co-op run can only be saved at a MAP_SELECT boundary (current=" + phase + ")");
        }
        try {
            ByteArrayOutputStream payloadBuf = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(payloadBuf);
            out.writeUTF(SAVE_HEADER);
            out.writeUTF(mapMode.name());
            out.writeInt(ascensionLevel);
            out.writeInt(targetActs);
            out.writeLong(seed);
            out.writeInt(act);
            out.writeInt(floor);
            out.writeInt(act3BossesDefeated);
            out.writeUTF(currentNodeId);
            out.writeLong(combatCounter);
            out.writeUTF(lastCombatHash);
            out.writeInt(players.size());
            for (PlayerProfile p : players.values()) {
                out.writeUTF(p.id);
                out.writeUTF(p.characterClass);
                out.writeInt(p.currentHp);
                out.writeInt(p.maxHp);
                out.writeInt(p.gold);
                out.writeInt(p.energyMaster);
                out.writeInt(p.potionSlots);
                out.writeInt(p.shopRemovalCount);
                out.writeBoolean(p.rubyKey);
                out.writeBoolean(p.sapphireKey);
                out.writeBoolean(p.emeraldKey);
                out.writeInt(p.potions.size());
                for (String pot : p.potions) { out.writeUTF(pot); }
                out.writeInt(p.relics.size());
                for (String rel : p.relics) { out.writeUTF(rel); }
                out.writeInt(p.masterDeck.size());
                for (DeckCard dc : p.masterDeck) {
                    out.writeUTF(dc.stableId);
                    out.writeUTF(dc.cardId);
                    out.writeInt(dc.upgrades);
                    out.writeInt(dc.misc);
                }
                out.writeInt(p.nextDeckSeq);
            }
            out.flush();
            byte[] body = payloadBuf.toByteArray();
            String digest = Checksums.sha256(body);

            ByteArrayOutputStream full = new ByteArrayOutputStream();
            DataOutputStream fOut = new DataOutputStream(full);
            fOut.writeUTF(digest);
            fOut.writeInt(body.length);
            fOut.write(body);
            fOut.flush();
            return full.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Loads and verifies a multiplayer save snapshot into a fresh session at MAP_SELECT. */
    public static CoopRunState loadSave(byte[] data, String newSessionId) {
        if (data == null || data.length < 70 || data.length > 1024 * 1024) {
            throw new ProtocolException("Invalid save file length");
        }
        try {
            DataInputStream outer = new DataInputStream(new ByteArrayInputStream(data));
            String expectedDigest = outer.readUTF();
            int len = outer.readInt();
            if (len < 16 || len > 512 * 1024) { throw new ProtocolException("Invalid save body length"); }
            byte[] body = new byte[len];
            outer.readFully(body);
            if (outer.available() != 0) { throw new ProtocolException("Trailing bytes in save file"); }
            if (!Checksums.sha256(body).equals(expectedDigest)) {
                throw new ProtocolException("Save file integrity checksum mismatch");
            }
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
            String header = in.readUTF();
            MapMode savedMapMode;
            int savedAsc = 0;
            boolean hasV3Fields = false;
            boolean hasV4Fields = false;
            if (SAVE_HEADER.equals(header)) {
                savedMapMode = MapMode.valueOf(in.readUTF());
                savedAsc = in.readInt();
                hasV3Fields = true;
                hasV4Fields = true;
            } else if (SAVE_HEADER_V3.equals(header)) {
                savedMapMode = MapMode.valueOf(in.readUTF());
                savedAsc = in.readInt();
                hasV3Fields = true;
            } else if (SAVE_HEADER_V2.equals(header)) {
                savedMapMode = MapMode.valueOf(in.readUTF());
            } else if (SAVE_HEADER_V1.equals(header)) {
                savedMapMode = MapMode.COMPACT;
            } else {
                throw new ProtocolException("Unsupported save format: " + header);
            }
            int targetActs = in.readInt();
            long seed = in.readLong();
            int act = in.readInt();
            int floor = in.readInt();
            int savedAct3Bosses = hasV4Fields ? in.readInt() : 0;
            String nodeId = in.readUTF();
            long combatCounter = in.readLong();
            String lastCombatHash = in.readUTF();
            int count = in.readInt();
            if (count < 2 || count > 4 || act < 1 || act > targetActs) {
                throw new ProtocolException("Invalid save player count or act");
            }
            List<String> roster = new ArrayList<String>();
            List<PlayerProfile> loaded = new ArrayList<PlayerProfile>();
            for (int i = 0; i < count; i++) {
                String pid = Command.checkedIdentifier(in.readUTF(), "player");
                roster.add(pid);
                PlayerProfile p = new PlayerProfile(pid);
                p.characterClass = in.readUTF();
                if (!isVanillaClass(p.characterClass)) { throw new ProtocolException("Invalid saved class"); }
                p.lobbyReady = true;
                p.currentHp = in.readInt();
                p.maxHp = in.readInt();
                p.gold = in.readInt();
                p.energyMaster = in.readInt();
                p.potionSlots = in.readInt();
                if (hasV3Fields) {
                    p.shopRemovalCount = in.readInt();
                    p.rubyKey = in.readBoolean();
                    p.sapphireKey = in.readBoolean();
                    p.emeraldKey = in.readBoolean();
                }
                int pCount = in.readInt();
                for (int j = 0; j < pCount; j++) { p.potions.add(in.readUTF()); }
                int rCount = in.readInt();
                for (int j = 0; j < rCount; j++) { p.relics.add(in.readUTF()); }
                int dCount = in.readInt();
                for (int j = 0; j < dCount; j++) {
                    String sid = in.readUTF();
                    String cid = in.readUTF();
                    int upg = in.readInt();
                    int misc = hasV4Fields ? in.readInt() : 0;
                    p.masterDeck.add(new DeckCard(sid, cid, upg, misc));
                }
                p.nextDeckSeq = in.readInt();
                loaded.add(p);
            }
            if (in.available() != 0) { throw new ProtocolException("Trailing bytes in save body"); }
            CoopRunState state = new CoopRunState(newSessionId, roster, targetActs, savedMapMode, savedAsc);
            state.seed = seed;
            state.act = act;
            state.floor = floor;
            state.act3BossesDefeated = savedAct3Bosses;
            state.currentNodeId = nodeId;
            state.combatCounter = combatCounter;
            state.lastCombatHash = lastCombatHash;
            state.phase = Phase.MAP_SELECT;
            for (PlayerProfile p : loaded) {
                state.players.put(p.id, p);
            }
            state.buildActMap(act);
            if (!nodeId.isEmpty() && !state.mapNodes.containsKey(nodeId)) {
                throw new ProtocolException("Saved node not found in Act " + act + " map: " + nodeId);
            }
            return state;
        } catch (IOException error) {
            throw new ProtocolException("Corrupt save file");
        }
    }

    public synchronized List<String> validNextNodes() {
        if (currentNodeId.isEmpty()) {
            return startNodesForAct(act);
        }
        return mapNodes.get(currentNodeId).nextNodes;
    }

    public synchronized boolean allLobbyReady() {
        for (PlayerProfile p : players.values()) {
            if (p.characterClass.isEmpty() || !p.lobbyReady) { return false; }
        }
        return true;
    }

    public synchronized boolean allVoted() {
        for (PlayerProfile p : players.values()) {
            if (p.votedNodeId.isEmpty()) { return false; }
        }
        return true;
    }

    public synchronized boolean allLeftRoom() {
        for (PlayerProfile p : players.values()) {
            if (!p.roomLeft) { return false; }
        }
        return true;
    }

    public synchronized String resolveVotedNode() {
        if (!allVoted()) { throw new IllegalStateException("Not all players have voted"); }
        TreeMap<String, Integer> tally = new TreeMap<String, Integer>();
        for (PlayerProfile p : players.values()) {
            Integer cur = tally.get(p.votedNodeId);
            tally.put(p.votedNodeId, cur == null ? 1 : cur + 1);
        }
        int bestCount = 0;
        for (int c : tally.values()) { if (c > bestCount) { bestCount = c; } }
        List<String> tied = new ArrayList<String>();
        for (Map.Entry<String, Integer> e : tally.entrySet()) {
            if (e.getValue() == bestCount) { tied.add(e.getKey()); }
        }
        int pick = (int) Math.abs(mix(seed, floor, (int) acceptedSequence, 99) % tied.size());
        return tied.get(pick);
    }

    private DeckCard findDeckCard(PlayerProfile p, String stableId) {
        for (DeckCard c : p.masterDeck) { if (c.stableId.equals(stableId)) { return c; } }
        return null;
    }

    private void requirePhase(Phase expected) {
        if (phase != expected) { throw new ProtocolException("Expected phase " + expected + " but was " + phase); }
    }

    private PlayerProfile requirePlayer(String id) {
        PlayerProfile p = players.get(id);
        if (p == null) { throw new ProtocolException("Unknown player: " + id); }
        return p;
    }

    public synchronized boolean allPlayersHaveAllKeys() {
        for (PlayerProfile p : players.values()) {
            if (!p.hasAllKeys()) { return false; }
        }
        return true;
    }

    public synchronized boolean allPlayersHaveEmeraldKey() {
        for (PlayerProfile p : players.values()) {
            if (!p.emeraldKey) { return false; }
        }
        return true;
    }

    public synchronized String sessionId() { return sessionId; }
    public synchronized int targetActs() { return targetActs; }
    public synchronized int ascensionLevel() { return ascensionLevel; }
    public synchronized MapMode mapMode() { return mapMode; }
    public synchronized Map<String, MapNode> mapNodes() { return Collections.unmodifiableMap(new LinkedHashMap<String, MapNode>(mapNodes)); }
    public synchronized Phase phase() { return phase; }
    public synchronized long seed() { return seed; }
    public synchronized int act() { return act; }
    public synchronized int floor() { return floor; }
    public synchronized int act3BossesDefeated() { return act3BossesDefeated; }
    public synchronized String currentNodeId() { return currentNodeId; }
    public synchronized MapNode currentNode() { return mapNodes.get(currentNodeId); }
    public synchronized MapNode node(String id) { return mapNodes.get(id); }
    public synchronized long combatCounter() { return combatCounter; }
    public synchronized long acceptedSequence() { return acceptedSequence; }
    public synchronized String lastCombatHash() { return lastCombatHash; }
    public synchronized List<String> roster() { return new ArrayList<String>(players.keySet()); }
    public synchronized PlayerProfile player(String id) { return requirePlayer(id); }

    public synchronized byte[] canonicalBytes() {
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(b);
            out.writeUTF("coop-run-state/v5");
            out.writeUTF(sessionId);
            out.writeUTF(mapMode.name());
            out.writeInt(ascensionLevel);
            out.writeInt(targetActs);
            out.writeUTF(phase.name());
            out.writeLong(seed);
            out.writeInt(act);
            out.writeInt(floor);
            out.writeInt(act3BossesDefeated);
            out.writeUTF(currentNodeId);
            out.writeLong(combatCounter);
            out.writeLong(acceptedSequence);
            out.writeUTF(lastCombatHash);
            out.writeInt(players.size());
            for (PlayerProfile p : players.values()) {
                out.writeUTF(p.id);
                out.writeUTF(p.characterClass);
                out.writeBoolean(p.lobbyReady);
                out.writeInt(p.currentHp);
                out.writeInt(p.maxHp);
                out.writeInt(p.gold);
                out.writeInt(p.energyMaster);
                out.writeInt(p.potionSlots);
                out.writeInt(p.shopRemovalCount);
                out.writeBoolean(p.rubyKey);
                out.writeBoolean(p.sapphireKey);
                out.writeBoolean(p.emeraldKey);
                out.writeInt(p.potions.size());
                for (String pot : p.potions) { out.writeUTF(pot); }
                out.writeInt(p.relics.size());
                for (String rel : p.relics) { out.writeUTF(rel); }
                out.writeInt(p.masterDeck.size());
                for (DeckCard c : p.masterDeck) {
                    out.writeUTF(c.stableId);
                    out.writeUTF(c.cardId);
                    out.writeInt(c.upgrades);
                    out.writeInt(c.misc);
                }
                out.writeInt(p.nextDeckSeq);
                out.writeUTF(p.votedNodeId);
                out.writeBoolean(p.roomLeft);
                out.writeInt(p.rewardGold);
                out.writeBoolean(p.rewardGoldClaimed);
                out.writeInt(p.rewardCardOffers.size());
                for (String offer : p.rewardCardOffers) { out.writeUTF(offer); }
                out.writeBoolean(p.rewardCardResolved);
                out.writeUTF(p.rewardPotion);
                out.writeBoolean(p.rewardPotionResolved);
                out.writeUTF(p.rewardRelic);
                out.writeBoolean(p.rewardRelicResolved);
                out.writeInt(p.bossRelicOffers.size());
                for (String bo : p.bossRelicOffers) { out.writeUTF(bo); }
                out.writeBoolean(p.bossRelicResolved);
                out.writeBoolean(p.restActionTaken);
                out.writeInt(p.shopOffers.size());
                for (ShopOffer so : p.shopOffers) {
                    out.writeUTF(so.kind);
                    out.writeUTF(so.itemId);
                    out.writeInt(so.price);
                    out.writeBoolean(so.sold);
                }
                out.writeBoolean(p.shopRemovalUsed);
                out.writeUTF(p.treasureRelic);
                out.writeBoolean(p.treasureClaimed);
                out.writeUTF(p.currentEventId);
                out.writeBoolean(p.eventResolved);
            }
            out.flush();
            return b.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
