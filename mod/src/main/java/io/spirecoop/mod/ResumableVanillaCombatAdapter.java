package io.spirecoop.mod;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.megacrit.cardcrawl.actions.AbstractGameAction;
import com.megacrit.cardcrawl.actions.GameActionManager;
import com.megacrit.cardcrawl.actions.common.DiscardAction;
import com.megacrit.cardcrawl.actions.common.DiscardAtEndOfTurnAction;
import com.megacrit.cardcrawl.actions.common.DrawCardAction;
import com.megacrit.cardcrawl.actions.common.GainEnergyAndEnableControlsAction;
import com.megacrit.cardcrawl.actions.defect.TriggerEndOfTurnOrbsAction;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.cards.CardGroup;
import com.megacrit.cardcrawl.cards.CardQueueItem;
import com.megacrit.cardcrawl.cards.SoulGroup;
import com.megacrit.cardcrawl.cards.blue.Defend_Blue;
import com.megacrit.cardcrawl.cards.blue.Dualcast;
import com.megacrit.cardcrawl.cards.blue.Strike_Blue;
import com.megacrit.cardcrawl.cards.blue.Zap;
import com.megacrit.cardcrawl.cards.green.Acrobatics;
import com.megacrit.cardcrawl.cards.green.Defend_Green;
import com.megacrit.cardcrawl.cards.green.Neutralize;
import com.megacrit.cardcrawl.cards.green.Strike_Green;
import com.megacrit.cardcrawl.cards.green.Survivor;
import com.megacrit.cardcrawl.cards.purple.Defend_Watcher;
import com.megacrit.cardcrawl.cards.purple.Eruption;
import com.megacrit.cardcrawl.cards.purple.Strike_Purple;
import com.megacrit.cardcrawl.cards.purple.Vigilance;
import com.megacrit.cardcrawl.cards.red.Bash;
import com.megacrit.cardcrawl.cards.red.Cleave;
import com.megacrit.cardcrawl.cards.red.Defend_Red;
import com.megacrit.cardcrawl.cards.red.PommelStrike;
import com.megacrit.cardcrawl.cards.red.ShrugItOff;
import com.megacrit.cardcrawl.cards.red.Strike_Red;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.OverlayMenu;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.CardLibrary;
import com.megacrit.cardcrawl.helpers.FontHelper;
import com.megacrit.cardcrawl.helpers.MathHelper;
import com.megacrit.cardcrawl.helpers.MonsterHelper;
import com.megacrit.cardcrawl.helpers.PotionHelper;
import com.megacrit.cardcrawl.helpers.RelicLibrary;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.monsters.AbstractMonster;
import com.megacrit.cardcrawl.monsters.MonsterGroup;
import com.megacrit.cardcrawl.monsters.beyond.AwakenedOne;
import com.megacrit.cardcrawl.monsters.beyond.Darkling;
import com.megacrit.cardcrawl.monsters.beyond.Deca;
import com.megacrit.cardcrawl.monsters.beyond.Donu;
import com.megacrit.cardcrawl.monsters.beyond.Exploder;
import com.megacrit.cardcrawl.monsters.beyond.GiantHead;
import com.megacrit.cardcrawl.monsters.beyond.Maw;
import com.megacrit.cardcrawl.monsters.beyond.Nemesis;
import com.megacrit.cardcrawl.monsters.beyond.OrbWalker;
import com.megacrit.cardcrawl.monsters.beyond.Reptomancer;
import com.megacrit.cardcrawl.monsters.beyond.SnakeDagger;
import com.megacrit.cardcrawl.monsters.beyond.Repulsor;
import com.megacrit.cardcrawl.monsters.beyond.Spiker;
import com.megacrit.cardcrawl.monsters.beyond.SpireGrowth;
import com.megacrit.cardcrawl.monsters.beyond.TimeEater;
import com.megacrit.cardcrawl.monsters.beyond.Transient;
import com.megacrit.cardcrawl.monsters.beyond.WrithingMass;
import com.megacrit.cardcrawl.monsters.city.BanditBear;
import com.megacrit.cardcrawl.monsters.city.BanditLeader;
import com.megacrit.cardcrawl.monsters.city.BanditPointy;
import com.megacrit.cardcrawl.monsters.city.BookOfStabbing;
import com.megacrit.cardcrawl.monsters.city.BronzeAutomaton;
import com.megacrit.cardcrawl.monsters.city.Byrd;
import com.megacrit.cardcrawl.monsters.city.Centurion;
import com.megacrit.cardcrawl.monsters.city.Champ;
import com.megacrit.cardcrawl.monsters.city.Chosen;
import com.megacrit.cardcrawl.monsters.city.GremlinLeader;
import com.megacrit.cardcrawl.monsters.city.Healer;
import com.megacrit.cardcrawl.monsters.city.Mugger;
import com.megacrit.cardcrawl.monsters.city.ShelledParasite;
import com.megacrit.cardcrawl.monsters.city.SnakePlant;
import com.megacrit.cardcrawl.monsters.city.Snecko;
import com.megacrit.cardcrawl.monsters.city.SphericGuardian;
import com.megacrit.cardcrawl.monsters.city.Taskmaster;
import com.megacrit.cardcrawl.monsters.city.TheCollector;
import com.megacrit.cardcrawl.monsters.ending.CorruptHeart;
import com.megacrit.cardcrawl.monsters.ending.SpireShield;
import com.megacrit.cardcrawl.monsters.ending.SpireSpear;
import com.megacrit.cardcrawl.monsters.exordium.AcidSlime_L;
import com.megacrit.cardcrawl.monsters.exordium.AcidSlime_M;
import com.megacrit.cardcrawl.monsters.exordium.AcidSlime_S;
import com.megacrit.cardcrawl.monsters.exordium.Cultist;
import com.megacrit.cardcrawl.monsters.exordium.FungiBeast;
import com.megacrit.cardcrawl.monsters.exordium.GremlinFat;
import com.megacrit.cardcrawl.monsters.exordium.GremlinNob;
import com.megacrit.cardcrawl.monsters.exordium.GremlinTsundere;
import com.megacrit.cardcrawl.monsters.exordium.GremlinWarrior;
import com.megacrit.cardcrawl.monsters.exordium.GremlinWizard;
import com.megacrit.cardcrawl.monsters.exordium.Hexaghost;
import com.megacrit.cardcrawl.monsters.exordium.JawWorm;
import com.megacrit.cardcrawl.monsters.exordium.Lagavulin;
import com.megacrit.cardcrawl.monsters.exordium.Looter;
import com.megacrit.cardcrawl.monsters.exordium.LouseDefensive;
import com.megacrit.cardcrawl.monsters.exordium.LouseNormal;
import com.megacrit.cardcrawl.monsters.exordium.Sentry;
import com.megacrit.cardcrawl.monsters.exordium.SlaverBlue;
import com.megacrit.cardcrawl.monsters.exordium.SlaverRed;
import com.megacrit.cardcrawl.monsters.exordium.SlimeBoss;
import com.megacrit.cardcrawl.monsters.exordium.SpikeSlime_M;
import com.megacrit.cardcrawl.monsters.exordium.SpikeSlime_S;
import com.megacrit.cardcrawl.monsters.exordium.TheGuardian;
import com.megacrit.cardcrawl.orbs.AbstractOrb;
import com.megacrit.cardcrawl.potions.AbstractPotion;
import com.megacrit.cardcrawl.potions.BlockPotion;
import com.megacrit.cardcrawl.potions.EnergyPotion;
import com.megacrit.cardcrawl.potions.FirePotion;
import com.megacrit.cardcrawl.potions.PotionSlot;
import com.megacrit.cardcrawl.potions.StrengthPotion;
import com.megacrit.cardcrawl.powers.AbstractPower;
import com.megacrit.cardcrawl.random.Random;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import com.megacrit.cardcrawl.relics.BurningBlood;
import com.megacrit.cardcrawl.relics.CrackedCore;
import com.megacrit.cardcrawl.relics.PureWater;
import com.megacrit.cardcrawl.relics.SnakeRing;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.MonsterRoom;
import com.megacrit.cardcrawl.scenes.AbstractScene;
import com.megacrit.cardcrawl.scenes.TheBottomScene;
import com.megacrit.cardcrawl.screens.CardRewardScreen;
import com.megacrit.cardcrawl.screens.select.GridCardSelectScreen;
import com.megacrit.cardcrawl.screens.select.HandCardSelectScreen;
import com.megacrit.cardcrawl.ui.buttons.DynamicBanner;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import com.megacrit.cardcrawl.ui.panels.TopPanel;
import com.megacrit.cardcrawl.vfx.AbstractGameEffect;
import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.CardPlayInput;
import io.spirecoop.core.CombatStateSynchronizer;
import io.spirecoop.core.Command;
import io.spirecoop.core.CoopRunState;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerSyncSnapshot;
import io.spirecoop.core.PotionUseInput;
import io.spirecoop.core.ResumableActionAdapter;
import io.spirecoop.core.RunRngSet;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Multi-queue resumable vanilla combat adapter for PlayerQueueDriver.
 * Supports 2-4 players across all four vanilla characters, general vanilla cards/relics/powers,
 * USE_POTION actions, multi-enemy targeting with STS2-style intent target previews, START_BATTLE
 * lifecycle, and independent suspended native contexts.
 */
final class ResumableVanillaCombatAdapter implements ResumableActionAdapter {
    static final String SCOPE = "resumable-vanilla-combat";
    private static int activeScopeDepth;
    private static AbstractScene sharedSilentScene;

    static boolean isActiveScope() { return activeScopeDepth > 0; }

    private static AbstractScene silentScene() {
        if (sharedSilentScene == null) {
            sharedSilentScene = new TheBottomScene() {
                @Override public void fadeOutAmbiance() { }
                @Override public void fadeInAmbiance() { }
            };
        }
        return sharedSilentScene;
    }

    private static int scaleCoopHp(int baseHp, int playerCount) {
        return (int) Math.round(baseHp * (1.0 + 0.55 * Math.max(0, playerCount - 1)));
    }

    private final LinkedHashMap<String, Actor> actors = new LinkedHashMap<String, Actor>();
    private final LinkedHashMap<Field, Object> globals = new LinkedHashMap<Field, Object>();
    private final IdentityHashMap<AbstractCard, String> identities = new IdentityHashMap<AbstractCard, String>();
    private final TreeMap<Long, ActionContext> suspended = new TreeMap<Long, ActionContext>();
    private final MonsterRoom room = new MonsterRoom();
    private final MapRoomNode node = new MapRoomNode(0, 0);
    private final LinkedHashMap<String, AbstractMonster> enemies = new LinkedHashMap<String, AbstractMonster>();
    private final LinkedHashMap<String, String> enemyTargets = new LinkedHashMap<String, String>();
    private final String fixture;
    private final long combatGeneration;

    private AbstractMonster enemy;
    private ActionContext active;
    private long lastCompletedAction;
    private int enemyTurnIndex;
    private int enemyTurnLimit;
    private int playerPhaseIndex;
    private int round = 1;
    private String lastEnemyTarget = "none";
    private int lastEnemyBlockLoss;
    private int beforeEnemyBlock;
    private final Map<String, Integer> beforeEnemyBlocks = new LinkedHashMap<String, Integer>();
    private int poisonKills;
    private boolean victory;
    private boolean defeat;
    private int revivedPlayers;
    private String lastOutcome = "APPLIED";
    private boolean battleStarted;
    private int monsterPreparations;
    private int spawnedMonsters;
    private final boolean runBacked;
    private final boolean allPlayersEnemyEffects;
    private final RunRngSet initialRunRng;

    ResumableVanillaCombatAdapter() {
        this(System.getProperty("spirecoop.mqFixture", "concurrent-choice"), 1L);
    }

    ResumableVanillaCombatAdapter(String fixture) {
        this(fixture, 1L);
    }

    /** Reusable smoke-validation helper: validates all 55+ vanilla encounters at A0 & A20 using a single Actor. */
    private ResumableVanillaCombatAdapter(boolean encounterValidatorMode) {
        this.fixture = "smoke:all-encounters";
        this.combatGeneration = 9000L;
        this.runBacked = true;
        this.allPlayersEnemyEffects = true;
        this.initialRunRng = null;
        this.battleStarted = false;
        node.room = room;
        room.phase = AbstractRoom.RoomPhase.COMBAT;
        put("currMapNode", node);
        put("ascensionLevel", 0);
        put("isAscensionMode", false);
        put("isScreenUp", false);
        put("screen", AbstractDungeon.CurrentScreen.NONE);
        put("previousScreen", null);
        put("deathScreen", null);
        put("scene", silentScene());
        String[] rngNames = {"monsterRng", "mapRng", "eventRng", "merchantRng", "cardRng",
                "treasureRng", "relicRng", "potionRng", "monsterHpRng", "aiRng", "shuffleRng",
                "cardRandomRng", "miscRng"};
        for (int i = 0; i < rngNames.length; i++) {
            put(rngNames[i], new Random(20261225L + i));
        }
        try (GlobalScope ignored = new GlobalScope(globals)) {
            createActor("A", AbstractPlayer.PlayerClass.IRONCLAD, 3);
        }
    }

    private void smokeCheckOneEncounter(String encounterId, int asc) {
        put("ascensionLevel", asc);
        put("isAscensionMode", asc > 0);
        enemies.clear();
        enemy = null;
        try (GlobalScope ignored = new GlobalScope(globals)) {
            spawnRunEncounter(encounterId, 2, true, encounterId.contains("-elite-"));
            if (enemies.isEmpty()) { throw new IllegalStateException("No monsters spawned for " + encounterId); }
            room.monsters = new MonsterGroup(enemies.values().toArray(new AbstractMonster[enemies.size()]));
        }
        try (ActorScope ignored = new ActorScope(actors.get("A"))) {
            for (AbstractMonster m : enemies.values()) {
                m.init();
                m.usePreBattleAction();
                m.rollMove();
                m.createIntent();
                if (m.maxHealth <= 0 || m.intent == null || m.intent == AbstractMonster.Intent.DEBUG) {
                    throw new IllegalStateException("Invalid monster state for " + encounterId + " A" + asc
                            + " (" + m.id + " hp=" + m.maxHealth + " intent=" + m.intent + ")");
                }
            }
        }
    }

    /** Constructs a real vanilla combat directly from persistent CoopRunState (cards, upgrades, relics, potions, HP, encounter). */
    ResumableVanillaCombatAdapter(CoopRunState runState) {
        CoopRunState.MapNode mapNode = runState.currentNode();
        if (mapNode == null) { throw new IllegalArgumentException("RunState has no active combat node"); }
        this.fixture = "run:" + mapNode.id;
        this.combatGeneration = runState.combatCounter();
        this.runBacked = true;
        this.allPlayersEnemyEffects = true;
        this.initialRunRng = null;
        this.battleStarted = false;
        node.room = room;
        room.phase = AbstractRoom.RoomPhase.COMBAT;
        put("currMapNode", node);
        put("ascensionLevel", runState.ascensionLevel());
        put("isAscensionMode", runState.ascensionLevel() > 0);
        put("isScreenUp", false);
        put("screen", AbstractDungeon.CurrentScreen.NONE);
        put("previousScreen", null);
        put("deathScreen", null);
        put("scene", silentScene());
        java.util.HashMap<String, Boolean> tips = new java.util.HashMap<String, Boolean>(
                com.megacrit.cardcrawl.helpers.TipTracker.tips);
        tips.put("SHUFFLE_TIP", true);
        tips.put("COMBAT_TIP", true);
        globals.put(field(com.megacrit.cardcrawl.helpers.TipTracker.class, "tips"), tips);
        String[] rngNames = {"monsterRng", "mapRng", "eventRng", "merchantRng", "cardRng",
                "treasureRng", "relicRng", "potionRng", "monsterHpRng", "aiRng", "shuffleRng",
                "cardRandomRng", "miscRng"};
        for (int i = 0; i < rngNames.length; i++) {
            put(rngNames[i], new Random(runState.seed() ^ (combatGeneration * 1009L) ^ (i * 37L)));
        }
        try (GlobalScope ignored = new GlobalScope(globals)) {
            spawnRunEncounter(mapNode.encounterId, runState.roster().size(),
                    runState.mapMode() == CoopRunState.MapMode.VANILLA_15, mapNode.burningElite);
            room.monsters = new MonsterGroup(enemies.values().toArray(new AbstractMonster[enemies.size()]));
            for (String pid : runState.roster()) {
                CoopRunState.PlayerProfile prof = runState.player(pid);
                createActor(pid, AbstractPlayer.PlayerClass.valueOf(prof.characterClass), prof.potionSlots);
            }
        }
        for (String pid : runState.roster()) {
            CoopRunState.PlayerProfile prof = runState.player(pid);
            Actor actor = actors.get(pid);
            actor.player.maxHealth = prof.maxHp;
            actor.player.currentHealth = prof.currentHp;
            actor.player.gold = prof.gold;
            actor.player.energy.energyMaster = prof.energyMaster;
            actor.player.energy.energy = prof.energyMaster;
            actor.energy = 0;
            for (CoopRunState.DeckCard dc : prof.masterDeck) {
                AbstractCard copy = CardLibrary.getCopy(dc.cardId, dc.upgrades, dc.misc);
                addMaster(pid, dc.stableId, copy);
            }
            for (String relicId : prof.relics) {
                AbstractRelic rel = RelicLibrary.getRelic(relicId);
                if (rel == null) { throw new IllegalStateException("Unknown vanilla relic: " + relicId); }
                actor.player.relics.add(rel.makeCopy());
            }
            for (int slot = 0; slot < prof.potions.size() && slot < actor.player.potions.size(); slot++) {
                String potId = prof.potions.get(slot);
                if (!"Potion Slot".equals(potId)) {
                    AbstractPotion pot = PotionHelper.getPotion(potId);
                    if (pot == null) { throw new IllegalStateException("Unknown vanilla potion: " + potId); }
                    givePotion(pid, slot, pot);
                }
            }
        }
        refreshEnemyTargets();
        try (ActorScope ignored = new ActorScope(actorAt(0))) {
            for (AbstractMonster monster : enemies.values()) {
                // Native MonsterRoom.onPlayerEntry() already called MonsterGroup.init() (which ran rollMove() once).
                // Calling rollMove() a second time would skip Turn-1 firstMove attacks (e.g., JawWorm Chomp -> Bellow)!
                if (monster.moveHistory == null || monster.moveHistory.isEmpty()) {
                    monster.init();
                } else {
                    monster.healthBarUpdatedEvent();
                }
                monster.applyPowers();
                monster.createIntent();
            }
        }
    }

    /**
     * STS2-aligned native constructor: hydrates combat strictly from a {@link CombatStateSynchronizer.SyncedCombatSetup}
     * (all peers' {@link PlayerSyncSnapshot} + Host-authoritative continuous {@link RunRngSet}) and spawns either
     * a live native {@link MonsterGroup}, a vanilla {@link MonsterHelper} encounter key, or an internal encounter ID.
     */
    ResumableVanillaCombatAdapter(CombatStateSynchronizer.SyncedCombatSetup setup,
                                  String encounterId,
                                  MonsterGroup nativeMonsters,
                                  boolean burningElite,
                                  int ascensionLevel) {
        if (setup == null || setup.players.isEmpty()) {
            throw new IllegalArgumentException("SyncedCombatSetup is required");
        }
        this.fixture = "sync:" + setup.epoch + ":" + (encounterId == null ? "native" : encounterId);
        this.combatGeneration = setup.epoch;
        this.runBacked = true;
        this.allPlayersEnemyEffects = true;
        this.initialRunRng = setup.runRng.copy();
        this.battleStarted = false;
        node.room = room;
        room.phase = AbstractRoom.RoomPhase.COMBAT;
        put("currMapNode", node);
        put("ascensionLevel", ascensionLevel);
        put("isAscensionMode", ascensionLevel > 0);
        put("isScreenUp", false);
        put("screen", AbstractDungeon.CurrentScreen.NONE);
        put("previousScreen", null);
        put("deathScreen", null);
        put("scene", silentScene());
        java.util.HashMap<String, Boolean> tips = new java.util.HashMap<String, Boolean>(
                com.megacrit.cardcrawl.helpers.TipTracker.tips);
        tips.put("SHUFFLE_TIP", true);
        tips.put("COMBAT_TIP", true);
        globals.put(field(com.megacrit.cardcrawl.helpers.TipTracker.class, "tips"), tips);

        // Hydrate shared combat RNG streams strictly from Host-synced continuous RunRngSet
        put("mapRng", VanillaRngBridge.toStsRandom(setup.runRng.map()));
        put("monsterRng", VanillaRngBridge.toStsRandom(setup.runRng.monster()));
        put("monsterHpRng", VanillaRngBridge.toStsRandom(setup.runRng.monsterHp()));
        put("aiRng", VanillaRngBridge.toStsRandom(setup.runRng.ai()));
        put("shuffleRng", VanillaRngBridge.toStsRandom(setup.runRng.shuffle()));
        put("cardRandomRng", VanillaRngBridge.toStsRandom(setup.runRng.cardRandom()));
        put("miscRng", VanillaRngBridge.toStsRandom(setup.runRng.combatMisc()));
        put("potionRng", VanillaRngBridge.toStsRandom(setup.runRng.combatPotion()));
        // Isolate out-of-combat streams inside combat so they never touch PlayerRngSet
        long neutralSeed = RunRngSet.mix64(setup.runRng.runSeed() ^ (setup.epoch * 0x9e3779b97f4a7c15L));
        put("eventRng", new Random(neutralSeed + 1));
        put("merchantRng", new Random(neutralSeed + 2));
        put("cardRng", new Random(neutralSeed + 3));
        put("treasureRng", new Random(neutralSeed + 4));
        put("relicRng", new Random(neutralSeed + 5));

        int partySize = setup.players.size();
        try (GlobalScope ignored = new GlobalScope(globals)) {
            if (nativeMonsters != null && nativeMonsters.monsters != null && !nativeMonsters.monsters.isEmpty()) {
                for (int i = 0; i < nativeMonsters.monsters.size(); i++) {
                    AbstractMonster m = nativeMonsters.monsters.get(i);
                    int scaled = scaleCoopHp(m.maxHealth, partySize);
                    addEnemy("enemy/" + i, m, scaled);
                }
                if (burningElite) {
                    for (AbstractMonster m : enemies.values()) {
                        int boosted = (int) Math.round(m.maxHealth * 1.25);
                        m.currentHealth = m.maxHealth = boosted;
                        m.powers.add(new com.megacrit.cardcrawl.powers.StrengthPower(m, 2));
                    }
                }
            } else if (encounterId != null && encounterId.startsWith("act")) {
                spawnRunEncounter(encounterId, partySize, true, burningElite);
            } else if (encounterId != null && !encounterId.isEmpty()) {
                MonsterGroup mg = MonsterHelper.getEncounter(encounterId);
                if (mg == null || mg.monsters == null || mg.monsters.isEmpty()) {
                    throw new IllegalArgumentException("Unknown vanilla encounter: " + encounterId);
                }
                for (int i = 0; i < mg.monsters.size(); i++) {
                    AbstractMonster m = mg.monsters.get(i);
                    int scaled = scaleCoopHp(m.maxHealth, partySize);
                    addEnemy("enemy/" + i, m, scaled);
                }
                if (burningElite) {
                    for (AbstractMonster m : enemies.values()) {
                        int boosted = (int) Math.round(m.maxHealth * 1.25);
                        m.currentHealth = m.maxHealth = boosted;
                        m.powers.add(new com.megacrit.cardcrawl.powers.StrengthPower(m, 2));
                    }
                }
            } else {
                throw new IllegalArgumentException("Either nativeMonsters or encounterId must be provided");
            }
            room.monsters = new MonsterGroup(enemies.values().toArray(new AbstractMonster[enemies.size()]));
            for (PlayerSyncSnapshot ps : setup.players) {
                createActor(ps.playerId(), AbstractPlayer.PlayerClass.valueOf(ps.characterClass()), ps.potionSlots());
            }
        }
        for (PlayerSyncSnapshot ps : setup.players) {
            Actor actor = actors.get(ps.playerId());
            actor.player.maxHealth = ps.maxHp();
            actor.player.currentHealth = ps.currentHp();
            actor.player.showHealthBar();
            actor.player.healthBarUpdatedEvent();
            actor.player.gold = ps.gold();
            actor.player.masterMaxOrbs = ps.maxOrbs();
            actor.player.masterHandSize = ps.handSize();
            actor.player.energy.energyMaster = ps.energyPerTurn();
            actor.player.energy.energy = ps.energyPerTurn();
            actor.energy = 0;
            int idx = 0;
            for (PlayerSyncSnapshot.CardEntry ce : ps.masterDeck()) {
                AbstractCard copy = CardLibrary.getCopy(ce.cardId, ce.upgrades, ce.misc);
                copy.inBottleFlame = ce.inBottleFlame;
                copy.inBottleLightning = ce.inBottleLightning;
                copy.inBottleTornado = ce.inBottleTornado;
                addMaster(ps.playerId(), ps.playerId() + "/deck/" + (++idx), copy);
            }
            for (PlayerSyncSnapshot.RelicEntry re : ps.relics()) {
                AbstractRelic rel = RelicLibrary.getRelic(re.relicId);
                if (rel == null) { throw new IllegalStateException("Unknown vanilla relic: " + re.relicId); }
                AbstractRelic inst = rel.makeCopy();
                inst.counter = re.counter;
                actor.player.relics.add(inst);
            }
            for (int slot = 0; slot < ps.potions().size() && slot < actor.player.potions.size(); slot++) {
                String potId = ps.potions().get(slot);
                if (!"Potion Slot".equals(potId)) {
                    AbstractPotion pot = PotionHelper.getPotion(potId);
                    if (pot == null) { throw new IllegalStateException("Unknown vanilla potion: " + potId); }
                    givePotion(ps.playerId(), slot, pot);
                }
            }
        }
        refreshEnemyTargets();
        try (ActorScope ignored = new ActorScope(actorAt(0))) {
            for (AbstractMonster monster : enemies.values()) {
                // Native MonsterRoom.onPlayerEntry() already called MonsterGroup.init() (which ran rollMove() once).
                // Calling rollMove() a second time would skip Turn-1 firstMove attacks (e.g., JawWorm Chomp -> Bellow)!
                if (monster.moveHistory == null || monster.moveHistory.isEmpty()) {
                    monster.init();
                } else {
                    monster.healthBarUpdatedEvent();
                }
                monster.applyPowers();
                monster.createIntent();
            }
        }
    }

    /** Exports continuous post-combat RunRngSet counters so the next combat resumes seamlessly. */
    RunRngSet exportRunRngSet() {
        if (initialRunRng == null) {
            throw new IllegalStateException("Adapter was not created from a SyncedCombatSetup");
        }
        Random hpRng = (Random) globals.get(field(AbstractDungeon.class, "monsterHpRng"));
        Random aiRng = (Random) globals.get(field(AbstractDungeon.class, "aiRng"));
        Random shufRng = (Random) globals.get(field(AbstractDungeon.class, "shuffleRng"));
        Random cardRandRng = (Random) globals.get(field(AbstractDungeon.class, "cardRandomRng"));
        Random miscRng = (Random) globals.get(field(AbstractDungeon.class, "miscRng"));
        Random potRng = (Random) globals.get(field(AbstractDungeon.class, "potionRng"));
        return initialRunRng.withCombatCounters(
                hpRng == null ? initialRunRng.monsterHp().counter() : hpRng.counter,
                aiRng == null ? initialRunRng.ai().counter() : aiRng.counter,
                shufRng == null ? initialRunRng.shuffle().counter() : shufRng.counter,
                cardRandRng == null ? initialRunRng.cardRandom().counter() : cardRandRng.counter,
                miscRng == null ? initialRunRng.combatMisc().counter() : miscRng.counter,
                potRng == null ? initialRunRng.combatPotion().counter() : potRng.counter
        );
    }

    /** Exports post-combat PlayerSyncSnapshot (HP, MaxHP, Gold, Deck mutations, Relic counters, Potions). */
    PlayerSyncSnapshot exportPlayerSyncSnapshot(String playerId, PlayerSyncSnapshot baseline) {
        Actor actor = actors.get(playerId);
        if (actor == null) { throw new IllegalArgumentException("Unknown player: " + playerId); }
        List<PlayerSyncSnapshot.CardEntry> deck = new ArrayList<PlayerSyncSnapshot.CardEntry>(actor.player.masterDeck.size());
        for (AbstractCard c : actor.player.masterDeck.group) {
            deck.add(new PlayerSyncSnapshot.CardEntry(
                    c.cardID, Math.max(0, c.timesUpgraded), c.misc,
                    c.inBottleFlame, c.inBottleLightning, c.inBottleTornado));
        }
        List<PlayerSyncSnapshot.RelicEntry> relics = new ArrayList<PlayerSyncSnapshot.RelicEntry>(actor.player.relics.size());
        for (AbstractRelic r : actor.player.relics) {
            relics.add(new PlayerSyncSnapshot.RelicEntry(r.relicId, r.counter));
        }
        int slots = Math.max(baseline.potionSlots(), actor.player.potions.size());
        List<String> potions = new ArrayList<String>(slots);
        for (int i = 0; i < slots; i++) {
            if (i < actor.player.potions.size() && actor.player.potions.get(i) != null && actor.player.potions.get(i).ID != null) {
                potions.add(actor.player.potions.get(i).ID);
            } else {
                potions.add("Potion Slot");
            }
        }
        int maxHp = Math.max(1, actor.player.maxHealth);
        int curHp = Math.max(0, Math.min(maxHp, actor.player.currentHealth));
        return new PlayerSyncSnapshot(
                playerId,
                actor.player.chosenClass.name(),
                curHp,
                maxHp,
                Math.max(0, actor.player.gold),
                Math.max(0, Math.min(10, actor.player.masterMaxOrbs)),
                Math.max(0, Math.min(20, actor.player.energy.energyMaster)),
                Math.max(1, Math.min(20, actor.player.masterHandSize)),
                slots,
                baseline.purgeCost(),
                baseline.hasRubyKey(),
                baseline.hasSapphireKey(),
                baseline.hasEmeraldKey(),
                deck,
                relics,
                potions,
                baseline.playerRng()
        );
    }

    private void spawnRunEncounter(String encounterId, int partySize, boolean vanillaScaling, boolean burningElite) {
        if ("act1-slimes".equals(encounterId)) {
            addEnemy("enemy/0", new AcidSlime_S(800.0f, 300.0f, 0), vanillaScaling ? scaleCoopHp(14, partySize) : 18);
            addEnemy("enemy/1", new SpikeSlime_S(1050.0f, 300.0f, 0), vanillaScaling ? scaleCoopHp(14, partySize) : 18);
        } else if ("act1-cultist-slime".equals(encounterId)) {
            addEnemy("enemy/0", new JawWorm(800.0f, 300.0f, true), vanillaScaling ? scaleCoopHp(42, partySize) : 26);
            addEnemy("enemy/1", new LouseNormal(1050.0f, 300.0f), vanillaScaling ? scaleCoopHp(14, partySize) : 18);
        } else if ("act1-cultist".equals(encounterId)) {
            addEnemy("enemy/0", new Cultist(800.0f, 300.0f, false), scaleCoopHp(50, partySize));
        } else if ("act1-jawworm".equals(encounterId)) {
            addEnemy("enemy/0", new JawWorm(800.0f, 300.0f, false), scaleCoopHp(42, partySize));
        } else if ("act1-louses2".equals(encounterId)) {
            addEnemy("enemy/0", new LouseNormal(800.0f, 300.0f), scaleCoopHp(13, partySize));
            addEnemy("enemy/1", new LouseDefensive(1050.0f, 300.0f), scaleCoopHp(14, partySize));
        } else if ("act1-small-slimes".equals(encounterId)) {
            addEnemy("enemy/0", new SpikeSlime_M(800.0f, 300.0f), scaleCoopHp(30, partySize));
            addEnemy("enemy/1", new AcidSlime_S(1050.0f, 300.0f, 0), scaleCoopHp(12, partySize));
        } else if ("act1-large-slime".equals(encounterId)) {
            addEnemy("enemy/0", new AcidSlime_L(900.0f, 300.0f), scaleCoopHp(68, partySize));
        } else if ("act1-gremlin-gang".equals(encounterId)) {
            addEnemy("enemy/0", new GremlinFat(-320.0f, 25.0f), scaleCoopHp(15, partySize));
            addEnemy("enemy/1", new GremlinWarrior(-160.0f, -12.0f), scaleCoopHp(22, partySize));
            addEnemy("enemy/2", new GremlinTsundere(25.0f, 35.0f), scaleCoopHp(14, partySize));
            addEnemy("enemy/3", new GremlinWizard(205.0f, 40.0f), scaleCoopHp(23, partySize));
        } else if ("act1-louses3".equals(encounterId)) {
            addEnemy("enemy/0", new LouseNormal(-350.0f, 25.0f), scaleCoopHp(13, partySize));
            addEnemy("enemy/1", new LouseDefensive(-125.0f, 10.0f), scaleCoopHp(14, partySize));
            addEnemy("enemy/2", new LouseNormal(80.0f, 30.0f), scaleCoopHp(13, partySize));
        } else if ("act1-exordium-thugs".equals(encounterId)) {
            addEnemy("enemy/0", new LouseNormal(-200.0f, 10.0f), scaleCoopHp(14, partySize));
            addEnemy("enemy/1", new SlaverBlue(120.0f, 0.0f), scaleCoopHp(48, partySize));
        } else if ("act1-exordium-wildlife".equals(encounterId)) {
            addEnemy("enemy/0", new FungiBeast(-200.0f, 10.0f), scaleCoopHp(25, partySize));
            addEnemy("enemy/1", new LouseDefensive(120.0f, 10.0f), scaleCoopHp(14, partySize));
        } else if ("act1-slime-horde".equals(encounterId)) {
            addEnemy("enemy/0", new SpikeSlime_S(-380.0f, -4.0f, 0), scaleCoopHp(12, partySize));
            addEnemy("enemy/1", new AcidSlime_S(-220.0f, 8.0f, 0), scaleCoopHp(12, partySize));
            addEnemy("enemy/2", new SpikeSlime_S(-40.0f, -10.0f, 0), scaleCoopHp(12, partySize));
            addEnemy("enemy/3", new AcidSlime_S(140.0f, 4.0f, 0), scaleCoopHp(12, partySize));
        } else if ("act1-looters".equals(encounterId)) {
            addEnemy("enemy/0", new Looter(800.0f, 300.0f), scaleCoopHp(46, partySize));
            addEnemy("enemy/1", new AcidSlime_M(1050.0f, 300.0f), scaleCoopHp(30, partySize));
        } else if ("act1-fungi".equals(encounterId)) {
            addEnemy("enemy/0", new FungiBeast(800.0f, 300.0f), scaleCoopHp(24, partySize));
            addEnemy("enemy/1", new FungiBeast(1050.0f, 300.0f), scaleCoopHp(24, partySize));
        } else if ("act1-slavers".equals(encounterId)) {
            addEnemy("enemy/0", new SlaverBlue(800.0f, 300.0f), scaleCoopHp(48, partySize));
            addEnemy("enemy/1", new SlaverRed(1050.0f, 300.0f), scaleCoopHp(48, partySize));
        } else if ("act1-elite-nob".equals(encounterId)) {
            if (vanillaScaling) {
                addEnemy("enemy/0", new GremlinNob(900.0f, 300.0f), scaleCoopHp(84, partySize));
            } else {
                addEnemy("enemy/0", new JawWorm(800.0f, 300.0f, true), 34);
                addEnemy("enemy/1", new LouseNormal(1050.0f, 300.0f), 18);
            }
        } else if ("act1-elite-lagavulin".equals(encounterId)) {
            addEnemy("enemy/0", new Lagavulin(true), scaleCoopHp(112, partySize));
        } else if ("act1-elite-sentries".equals(encounterId)) {
            addEnemy("enemy/0", new Sentry(-330.0f, 25.0f), scaleCoopHp(40, partySize));
            addEnemy("enemy/1", new Sentry(-85.0f, 10.0f), scaleCoopHp(40, partySize));
            addEnemy("enemy/2", new Sentry(160.0f, 30.0f), scaleCoopHp(40, partySize));
        } else if ("act1-boss-guardian".equals(encounterId)) {
            addEnemy("enemy/0", new TheGuardian(), scaleCoopHp(240, partySize));
        } else if ("act1-boss-hexaghost".equals(encounterId)) {
            addEnemy("enemy/0", new Hexaghost(), scaleCoopHp(250, partySize));
        } else if ("act1-boss-slimeboss".equals(encounterId)) {
            addEnemy("enemy/0", new SlimeBoss(), scaleCoopHp(140, partySize));
        } else if ("act1-boss-slime".equals(encounterId)) {
            addEnemy("enemy/0", new AcidSlime_M(920.0f, 300.0f), 42);
        } else if ("act2-chosen-mugger".equals(encounterId)) {
            addEnemy("enemy/0", new Chosen(800.0f, 300.0f), vanillaScaling ? scaleCoopHp(95, partySize) : 26);
            addEnemy("enemy/1", new Mugger(1050.0f, 300.0f), vanillaScaling ? scaleCoopHp(48, partySize) : 22);
        } else if ("act2-byrds".equals(encounterId)) {
            addEnemy("enemy/0", new Byrd(-360.0f, 50.0f), scaleCoopHp(28, partySize));
            addEnemy("enemy/1", new Byrd(-80.0f, 60.0f), scaleCoopHp(28, partySize));
            addEnemy("enemy/2", new Byrd(200.0f, 50.0f), scaleCoopHp(28, partySize));
        } else if ("act2-spheric".equals(encounterId)) {
            addEnemy("enemy/0", new SphericGuardian(), scaleCoopHp(20, partySize));
        } else if ("act2-snakeplant".equals(encounterId)) {
            addEnemy("enemy/0", new SnakePlant(-30.0f, -30.0f), scaleCoopHp(78, partySize));
        } else if ("act2-snecko".equals(encounterId)) {
            addEnemy("enemy/0", new Snecko(), scaleCoopHp(116, partySize));
        } else if ("act2-centurion-healer".equals(encounterId)) {
            addEnemy("enemy/0", new Centurion(-200.0f, 15.0f), scaleCoopHp(78, partySize));
            addEnemy("enemy/1", new Healer(120.0f, 20.0f), scaleCoopHp(50, partySize));
        } else if ("act2-chosen-alone".equals(encounterId)) {
            addEnemy("enemy/0", new Chosen(0.0f, 0.0f), scaleCoopHp(96, partySize));
        } else if ("act2-parasite-alone".equals(encounterId)) {
            addEnemy("enemy/0", new ShelledParasite(0.0f, 0.0f), scaleCoopHp(70, partySize));
        } else if ("act2-mugger-looter".equals(encounterId)) {
            addEnemy("enemy/0", new Looter(-200.0f, 15.0f), scaleCoopHp(46, partySize));
            addEnemy("enemy/1", new Mugger(135.0f, 0.0f), scaleCoopHp(50, partySize));
        } else if ("act2-bandits".equals(encounterId)) {
            addEnemy("enemy/0", new BanditPointy(-320.0f, 0.0f), scaleCoopHp(30, partySize));
            addEnemy("enemy/1", new BanditLeader(-75.0f, -6.0f), scaleCoopHp(38, partySize));
            addEnemy("enemy/2", new BanditBear(150.0f, -6.0f), scaleCoopHp(42, partySize));
        } else if ("act2-chosen-byrd".equals(encounterId)) {
            addEnemy("enemy/0", new Byrd(-170.0f, 55.0f), scaleCoopHp(28, partySize));
            addEnemy("enemy/1", new Chosen(80.0f, 0.0f), scaleCoopHp(95, partySize));
        } else if ("act2-chosen-cultist".equals(encounterId)) {
            addEnemy("enemy/0", new Cultist(-230.0f, 15.0f, false), scaleCoopHp(50, partySize));
            addEnemy("enemy/1", new Chosen(100.0f, 25.0f), scaleCoopHp(95, partySize));
        } else if ("act2-parasite-fungi".equals(encounterId)) {
            addEnemy("enemy/0", new ShelledParasite(-260.0f, 15.0f), scaleCoopHp(70, partySize));
            addEnemy("enemy/1", new FungiBeast(120.0f, 0.0f), scaleCoopHp(26, partySize));
        } else if ("act2-sentry-spheric".equals(encounterId)) {
            addEnemy("enemy/0", new Sentry(-305.0f, 30.0f), scaleCoopHp(42, partySize));
            addEnemy("enemy/1", new SphericGuardian(), scaleCoopHp(20, partySize));
        } else if ("act2-elite-stabbing".equals(encounterId)) {
            addEnemy("enemy/0", new BookOfStabbing(), scaleCoopHp(164, partySize));
        } else if ("act2-elite-leader".equals(encounterId)) {
            addEnemy("enemy/0", new GremlinWarrior(-366.0f, -4.0f), scaleCoopHp(22, partySize));
            addEnemy("enemy/1", new GremlinFat(-170.0f, 6.0f), scaleCoopHp(16, partySize));
            addEnemy("enemy/2", new GremlinLeader(), scaleCoopHp(145, partySize));
        } else if ("act2-elite-slavers".equals(encounterId)) {
            addEnemy("enemy/0", new SlaverBlue(-385.0f, -15.0f), scaleCoopHp(48, partySize));
            addEnemy("enemy/1", new Taskmaster(-133.0f, 0.0f), scaleCoopHp(58, partySize));
            addEnemy("enemy/2", new SlaverRed(125.0f, -30.0f), scaleCoopHp(48, partySize));
        } else if ("act2-boss-champ".equals(encounterId)) {
            addEnemy("enemy/0", new Champ(), scaleCoopHp(420, partySize));
        } else if ("act2-boss-automaton".equals(encounterId)) {
            addEnemy("enemy/0", new BronzeAutomaton(), scaleCoopHp(300, partySize));
        } else if ("act2-boss-collector".equals(encounterId)) {
            addEnemy("enemy/0", new TheCollector(), scaleCoopHp(282, partySize));
        } else if ("act2-boss-parasite".equals(encounterId)) {
            addEnemy("enemy/0", new ShelledParasite(920.0f, 300.0f), vanillaScaling ? scaleCoopHp(70, partySize) : 40);
        } else if ("act3-spiker-repulsor".equals(encounterId)) {
            addEnemy("enemy/0", new Spiker(800.0f, 300.0f), vanillaScaling ? scaleCoopHp(46, partySize) : 22);
            addEnemy("enemy/1", new Repulsor(1050.0f, 300.0f), vanillaScaling ? scaleCoopHp(32, partySize) : 22);
            if (vanillaScaling) { addEnemy("enemy/2", new Exploder(200.0f, 0.0f), scaleCoopHp(30, partySize)); }
        } else if ("act3-darklings".equals(encounterId)) {
            addEnemy("enemy/0", new Darkling(-440.0f, 10.0f), scaleCoopHp(52, partySize));
            addEnemy("enemy/1", new Darkling(-140.0f, 30.0f), scaleCoopHp(52, partySize));
            addEnemy("enemy/2", new Darkling(180.0f, -5.0f), scaleCoopHp(52, partySize));
        } else if ("act3-maw".equals(encounterId)) {
            addEnemy("enemy/0", new Maw(-70.0f, 20.0f), scaleCoopHp(300, partySize));
        } else if ("act3-spiregrowth".equals(encounterId)) {
            addEnemy("enemy/0", new SpireGrowth(), scaleCoopHp(175, partySize));
        } else if ("act3-writhing".equals(encounterId)) {
            addEnemy("enemy/0", new WrithingMass(), scaleCoopHp(160, partySize));
        } else if ("act3-transient".equals(encounterId)) {
            addEnemy("enemy/0", new Transient(), 999);
        } else if ("act3-orbwalker-single".equals(encounterId)) {
            addEnemy("enemy/0", new OrbWalker(-30.0f, 20.0f), scaleCoopHp(96, partySize));
        } else if ("act3-2orbwalkers".equals(encounterId)) {
            addEnemy("enemy/0", new OrbWalker(-250.0f, 32.0f), scaleCoopHp(96, partySize));
            addEnemy("enemy/1", new OrbWalker(150.0f, 26.0f), scaleCoopHp(96, partySize));
        } else if ("act3-3shapes".equals(encounterId)) {
            addEnemy("enemy/0", new Spiker(-360.0f, 15.0f), scaleCoopHp(48, partySize));
            addEnemy("enemy/1", new Repulsor(-80.0f, 10.0f), scaleCoopHp(34, partySize));
            addEnemy("enemy/2", new Exploder(200.0f, 15.0f), scaleCoopHp(30, partySize));
        } else if ("act3-4shapes".equals(encounterId)) {
            addEnemy("enemy/0", new Spiker(-465.0f, -20.0f), scaleCoopHp(48, partySize));
            addEnemy("enemy/1", new Repulsor(-240.0f, 16.0f), scaleCoopHp(34, partySize));
            addEnemy("enemy/2", new Exploder(-10.0f, -15.0f), scaleCoopHp(30, partySize));
            addEnemy("enemy/3", new Spiker(210.0f, 10.0f), scaleCoopHp(48, partySize));
        } else if ("act3-elite-gianthead".equals(encounterId)) {
            addEnemy("enemy/0", new GiantHead(), scaleCoopHp(500, partySize));
        } else if ("act3-elite-nemesis".equals(encounterId)) {
            addEnemy("enemy/0", new Nemesis(), scaleCoopHp(185, partySize));
        } else if ("act3-elite-reptomancer".equals(encounterId)) {
            addEnemy("enemy/0", new SnakeDagger(-150.0f, 160.0f), scaleCoopHp(22, partySize));
            addEnemy("enemy/1", new Reptomancer(), scaleCoopHp(185, partySize));
            addEnemy("enemy/2", new SnakeDagger(150.0f, 160.0f), scaleCoopHp(22, partySize));
        } else if ("act3-boss-donudeca".equals(encounterId)) {
            addEnemy("enemy/0", new Donu(), scaleCoopHp(250, partySize));
            addEnemy("enemy/1", new Deca(), scaleCoopHp(250, partySize));
        } else if ("act3-boss-timeeater".equals(encounterId)) {
            addEnemy("enemy/0", new TimeEater(), scaleCoopHp(456, partySize));
        } else if ("act3-boss-awakened".equals(encounterId)) {
            addEnemy("enemy/0", new Cultist(-400.0f, 15.0f, false), scaleCoopHp(50, partySize));
            addEnemy("enemy/1", new AwakenedOne(100.0f, 15.0f), scaleCoopHp(300, partySize));
        } else if ("act4-shield-spear".equals(encounterId)) {
            addEnemy("enemy/0", new SpireShield(), scaleCoopHp(115, partySize));
            addEnemy("enemy/1", new SpireSpear(), scaleCoopHp(165, partySize));
        } else if ("act4-boss-heart".equals(encounterId)) {
            addEnemy("enemy/0", new CorruptHeart(), scaleCoopHp(750, partySize));
        } else {
            addEnemy("enemy/0", new OrbWalker(920.0f, 300.0f), vanillaScaling ? scaleCoopHp(96, partySize) : 48);
        }
        if (burningElite && vanillaScaling) {
            for (AbstractMonster m : enemies.values()) {
                int boosted = (int) Math.round(m.maxHealth * 1.25);
                m.currentHealth = m.maxHealth = boosted;
                m.powers.add(new com.megacrit.cardcrawl.powers.StrengthPower(m, 2));
            }
        }
    }

    private void addEnemy(String id, AbstractMonster monster, int hp) {
        monster.currentHealth = monster.maxHealth = hp;
        monster.showHealthBar();
        monster.healthBarUpdatedEvent();
        enemies.put(id, monster);
        if (enemy == null) { enemy = monster; }
    }

    ResumableVanillaCombatAdapter(String fixture, long combatGeneration) {
        this.fixture = fixture;
        this.combatGeneration = combatGeneration;
        this.runBacked = false;
        this.allPlayersEnemyEffects = false;
        this.initialRunRng = null;
        if (!"concurrent-choice".equals(fixture) && !"dual-choice".equals(fixture)
                && !"suspend-kill".equals(fixture) && !"party4-all-classes".equals(fixture)
                && !"multi-combat-2".equals(fixture) && !"general-combat".equals(fixture)
                && !"arena-coop".equals(fixture) && !"choice-screens".equals(fixture)
                && !"vanilla-bosses".equals(fixture) && !"vanilla-splits-rebirth".equals(fixture)
                && !"vanilla-act4-heart".equals(fixture)) {
            throw new IllegalArgumentException("Unknown multi-queue fixture: " + fixture);
        }
        battleStarted = !usesStartBattle();
        node.room = room;
        room.phase = AbstractRoom.RoomPhase.COMBAT;
        put("currMapNode", node);
        int asc = "vanilla-act4-heart".equals(fixture) ? 20 : 0;
        put("ascensionLevel", asc);
        put("isAscensionMode", asc > 0);
        put("isScreenUp", false);
        put("screen", AbstractDungeon.CurrentScreen.NONE);
        put("previousScreen", null);
        put("deathScreen", null);
        put("scene", silentScene());
        java.util.HashMap<String, Boolean> tips = new java.util.HashMap<String, Boolean>(
                com.megacrit.cardcrawl.helpers.TipTracker.tips);
        tips.put("SHUFFLE_TIP", true);
        tips.put("COMBAT_TIP", true);
        globals.put(field(com.megacrit.cardcrawl.helpers.TipTracker.class, "tips"), tips);
        String[] rngNames = {"monsterRng", "mapRng", "eventRng", "merchantRng", "cardRng",
                "treasureRng", "relicRng", "potionRng", "monsterHpRng", "aiRng", "shuffleRng",
                "cardRandomRng", "miscRng"};
        for (int i = 0; i < rngNames.length; i++) {
            put(rngNames[i], new Random(20261213L + combatGeneration * 100L + i));
        }
        try (GlobalScope ignored = new GlobalScope(globals)) {
            if ("vanilla-bosses".equals(fixture)) {
                addEnemy("enemy/0", new TheGuardian(), 50);
                addEnemy("enemy/1", new Donu(), 45);
            } else if ("vanilla-splits-rebirth".equals(fixture)) {
                addEnemy("enemy/0", new SlimeBoss(), 36);
                addEnemy("enemy/1", new AwakenedOne(100.0f, 15.0f), 12);
            } else if ("vanilla-act4-heart".equals(fixture)) {
                addEnemy("enemy/0", new CorruptHeart(), 800);
                addEnemy("enemy/1", new SpireShield(), 125);
            } else {
                enemy = new AcidSlime_S(800.0f, 300.0f, 0);
                enemy.currentHealth = "suspend-kill".equals(fixture) ? 6
                        : "multi-combat-2".equals(fixture) ? 14
                        : "general-combat".equals(fixture) ? 25
                        : "arena-coop".equals(fixture) ? 45
                        : "party4-all-classes".equals(fixture) ? 120 : 100;
                enemy.maxHealth = enemy.currentHealth;
                enemy.setMove((byte) 1, AbstractMonster.Intent.ATTACK, 3);
                enemies.put("enemy/0", enemy);
                if ("general-combat".equals(fixture) || "arena-coop".equals(fixture)) {
                    AbstractMonster second = new AcidSlime_S(1050.0f, 300.0f, 0);
                    second.currentHealth = "general-combat".equals(fixture) ? 40 : 45;
                    second.maxHealth = second.currentHealth;
                    second.setMove((byte) 1, AbstractMonster.Intent.ATTACK, 3);
                    enemies.put("enemy/1", second);
                }
            }
            room.monsters = new MonsterGroup(enemies.values().toArray(new AbstractMonster[enemies.size()]));
            if ("party4-all-classes".equals(fixture)) {
                createActor("A", AbstractPlayer.PlayerClass.IRONCLAD);
                createActor("B", AbstractPlayer.PlayerClass.THE_SILENT);
                createActor("C", AbstractPlayer.PlayerClass.DEFECT);
                createActor("D", AbstractPlayer.PlayerClass.WATCHER);
            } else if ("vanilla-bosses".equals(fixture) || "vanilla-splits-rebirth".equals(fixture)
                    || "vanilla-act4-heart".equals(fixture)) {
                createActor("A", AbstractPlayer.PlayerClass.IRONCLAD);
                createActor("B", AbstractPlayer.PlayerClass.WATCHER);
            } else if ("choice-screens".equals(fixture)) {
                createActor("A", AbstractPlayer.PlayerClass.WATCHER);
                createActor("B", AbstractPlayer.PlayerClass.THE_SILENT);
                createActor("C", AbstractPlayer.PlayerClass.IRONCLAD);
            } else if ("general-combat".equals(fixture) || "arena-coop".equals(fixture)) {
                createActor("A", AbstractPlayer.PlayerClass.IRONCLAD);
                createActor("B", AbstractPlayer.PlayerClass.THE_SILENT);
            } else if ("dual-choice".equals(fixture)) {
                createActor("A", AbstractPlayer.PlayerClass.THE_SILENT);
                createActor("B", AbstractPlayer.PlayerClass.THE_SILENT);
            } else {
                createActor("A", AbstractPlayer.PlayerClass.THE_SILENT);
                createActor("B", AbstractPlayer.PlayerClass.IRONCLAD);
            }
        }
        if ("party4-all-classes".equals(fixture)) {
            setupParty4AllClasses();
        } else if ("vanilla-bosses".equals(fixture) || "vanilla-splits-rebirth".equals(fixture)
                || "vanilla-act4-heart".equals(fixture)) {
            setupVanillaBosses();
        } else if ("choice-screens".equals(fixture)) {
            setupChoiceScreens();
        } else if ("general-combat".equals(fixture)) {
            setupGeneralCombat();
        } else if ("arena-coop".equals(fixture)) {
            setupArenaCoop();
        } else if ("dual-choice".equals(fixture)) {
            add("A", "A/survivor", new Survivor());
            add("A", "A/spare-1", new Defend_Green());
            add("A", "A/strike", new Strike_Green());
            add("A", "A/defend", new Defend_Green());
            add("B", "B/survivor", new Survivor());
            add("B", "B/spare-1", new Defend_Green());
            add("B", "B/strike", new Strike_Green());
            add("B", "B/defend", new Defend_Green());
        } else if ("multi-combat-2".equals(fixture)) {
            add("A", "A/strike", new Strike_Green());
            add("A", "A/defend", new Defend_Green());
            add("B", "B/bash", new Bash());
            add("B", "B/strike", new Strike_Red());
        } else {
            add("A", "A/survivor", new Survivor());
            add("A", "A/spare-1", new Defend_Green());
            add("A", "A/strike", new Strike_Green());
            add("A", "A/defend", new Defend_Green());
            add("B", "B/bash", new Bash());
            add("B", "B/strike", new Strike_Red());
            add("B", "B/defend", new Defend_Red());
        }
        refreshEnemyTargets();
        try (ActorScope ignored = new ActorScope(actors.get("A"))) {
            for (AbstractMonster monster : enemies.values()) {
                if ("vanilla-bosses".equals(fixture) || "vanilla-splits-rebirth".equals(fixture)
                        || "vanilla-act4-heart".equals(fixture)) {
                    monster.rollMove();
                }
                monster.createIntent();
            }
        }
    }

    private boolean usesStartBattle() {
        return runBacked || "party4-all-classes".equals(fixture) || "arena-coop".equals(fixture)
                || "vanilla-bosses".equals(fixture) || "vanilla-splits-rebirth".equals(fixture)
                || "vanilla-act4-heart".equals(fixture);
    }

    private void setupVanillaBosses() {
        addMaster("A", "A/bash", new Bash());
        addMaster("A", "A/strike-1", new Strike_Red());
        addMaster("A", "A/strike-2", new Strike_Red());
        addMaster("A", "A/defend-1", new Defend_Red());
        addMaster("A", "A/defend-2", new Defend_Red());
        actors.get("A").player.relics.add(new BurningBlood());
        givePotion("A", 0, new FirePotion());

        addMaster("B", "B/eruption", new Eruption());
        addMaster("B", "B/strike-1", new Strike_Purple());
        addMaster("B", "B/strike-2", new Strike_Purple());
        addMaster("B", "B/defend-1", new Defend_Watcher());
        addMaster("B", "B/defend-2", new Defend_Watcher());
        actors.get("B").player.relics.add(new PureWater());

        for (Actor actor : actors.values()) {
            actor.energy = 0;
        }
    }

    private void setupChoiceScreens() {
        // A (Watcher): Cut Through Fate (Scry -> GRID anyNumber) + Wish (ChooseOneAction -> CARD_REWARD)
        add("A", "A/cut", CardLibrary.getCopy("CutThroughFate"));
        add("A", "A/wish", CardLibrary.getCopy("Wish"));
        addDraw("A", "A/draw-1", new Strike_Purple());
        addDraw("A", "A/draw-2", new Defend_Watcher());
        addDraw("A", "A/draw-3", new Strike_Purple());
        actors.get("A").energy = 5;

        // B (Silent): Prepared+ (draw 2, discard 2 -> multi-card HAND_SELECT numCardsToSelect=2)
        AbstractCard prep = CardLibrary.getCopy("Prepared", 1, 0);
        add("B", "B/prepared", prep);
        add("B", "B/strike-1", new Strike_Green());
        add("B", "B/defend-1", new Defend_Green());
        addDraw("B", "B/draw-1", new Strike_Green());
        addDraw("B", "B/draw-2", new Defend_Green());

        // C (Ironclad): Headbutt (discard pile -> GRID exact-1)
        add("C", "C/headbutt", CardLibrary.getCopy("Headbutt"));
        add("C", "C/strike-1", new Strike_Red());
        addDiscard("C", "C/disc-1", new Bash());
        addDiscard("C", "C/disc-2", new Defend_Red());
    }

    private void addDiscard(String owner, String stableId, AbstractCard card) {
        identities.put(card, stableId);
        actors.get(owner).player.discardPile.addToBottom(card);
    }

    private void setupGeneralCombat() {
        add("A", "A/cleave", new Cleave());
        add("A", "A/pommel", new PommelStrike());
        add("A", "A/shrug", new ShrugItOff());
        add("A", "A/bash", new Bash());
        addDraw("A", "A/draw-1", new Strike_Red());
        addDraw("A", "A/draw-2", new Defend_Red());
        givePotion("A", 0, new FirePotion());
        givePotion("A", 1, new BlockPotion());

        add("B", "B/acrobatics", new Acrobatics());
        add("B", "B/strike-1", new Strike_Green());
        add("B", "B/defend-1", new Defend_Green());
        addDraw("B", "B/draw-1", new Strike_Green());
        addDraw("B", "B/draw-2", new Defend_Green());
        addDraw("B", "B/draw-3", new Neutralize());
        givePotion("B", 0, new StrengthPotion());
        givePotion("B", 1, new EnergyPotion());
    }

    private void setupArenaCoop() {
        int aIdx = 0;
        for (String cardId : actors.get("A").player.getStartingDeck()) {
            addMaster("A", "A/deck/" + (aIdx++), CardLibrary.getCopy(cardId));
        }
        addMaster("A", "A/deck/" + (aIdx++), new Cleave());
        addMaster("A", "A/deck/" + (aIdx++), new PommelStrike());
        actors.get("A").player.relics.add(new BurningBlood());
        givePotion("A", 0, new FirePotion());
        givePotion("A", 1, new BlockPotion());

        int bIdx = 0;
        for (String cardId : actors.get("B").player.getStartingDeck()) {
            addMaster("B", "B/deck/" + (bIdx++), CardLibrary.getCopy(cardId));
        }
        addMaster("B", "B/deck/" + (bIdx++), new Acrobatics());
        actors.get("B").player.relics.add(new SnakeRing());
        givePotion("B", 0, new StrengthPotion());
        givePotion("B", 1, new EnergyPotion());

        for (Actor actor : actors.values()) {
            actor.energy = 0;
        }
    }

    private void setupParty4AllClasses() {
        addMaster("A", "A/bash", new Bash());
        addMaster("A", "A/strike-1", new Strike_Red());
        addMaster("A", "A/strike-2", new Strike_Red());
        addMaster("A", "A/defend-1", new Defend_Red());
        addMaster("A", "A/defend-2", new Defend_Red());
        actors.get("A").player.relics.add(new BurningBlood());

        addMaster("B", "B/survivor", new Survivor());
        addMaster("B", "B/spare-1", new Defend_Green());
        addMaster("B", "B/neutralize", new Neutralize());
        addMaster("B", "B/strike-1", new Strike_Green());
        addMaster("B", "B/strike-2", new Strike_Green());
        addMaster("B", "B/defend-1", new Defend_Green());
        addMaster("B", "B/defend-2", new Defend_Green());
        actors.get("B").player.relics.add(new SnakeRing());

        addMaster("C", "C/zap", new Zap());
        addMaster("C", "C/dualcast", new Dualcast());
        addMaster("C", "C/strike-1", new Strike_Blue());
        addMaster("C", "C/defend-1", new Defend_Blue());
        addMaster("C", "C/defend-2", new Defend_Blue());
        actors.get("C").player.relics.add(new CrackedCore());

        addMaster("D", "D/vigilance", new Vigilance());
        addMaster("D", "D/eruption", new Eruption());
        addMaster("D", "D/strike-1", new Strike_Purple());
        addMaster("D", "D/defend-1", new Defend_Watcher());
        addMaster("D", "D/defend-2", new Defend_Watcher());
        actors.get("D").player.relics.add(new PureWater());

        for (Actor actor : actors.values()) {
            actor.energy = 0;
        }
    }

    private void givePotion(String owner, int slot, AbstractPotion potion) {
        Actor actor = actors.get(owner);
        try (ActorScope ignored = new ActorScope(actor)) {
            potion.slot = slot;
            potion.initializeData();
            actor.player.potions.set(slot, potion);
        }
    }

    private void addMaster(String owner, String stableId, AbstractCard card) {
        Actor actor = actors.get(owner);
        identities.put(card, stableId);
        actor.deckIdentities.put(card.uuid, stableId);
        actor.player.masterDeck.addToBottom(card);
    }

    private void createActor(String id, AbstractPlayer.PlayerClass playerClass) {
        createActor(id, playerClass, 3);
    }

    private void createActor(String id, AbstractPlayer.PlayerClass playerClass, int potionSlotCount) {
        AbstractPlayer player = CardCrawlGame.characterManager.getCharacter(playerClass).newInstance();
        player.relics.clear();
        player.masterDeck.clear();
        player.hand.clear();
        player.drawPile.clear();
        player.discardPile.clear();
        player.exhaustPile.clear();
        player.limbo.clear();
        player.potionSlots = potionSlotCount;
        player.potions.clear();
        for (int i = 0; i < player.potionSlots; i++) {
            player.potions.add(new PotionSlot(i));
        }
        player.energy.energyMaster = 3;
        player.energy.energy = 3;
        Actor actor = new Actor(id, player);
        actors.put(id, actor);
        LinkedHashMap<Field, Object> initial = new LinkedHashMap<Field, Object>();
        initial.put(field(AbstractDungeon.class, "player"), player);
        try (GlobalScope ignored = new GlobalScope(initial)) {
            actor.overlay = new OverlayMenu(player);
            actor.topPanel = new TopPanel();
            actor.topPanel.setPlayerName();
        }
    }

    private void add(String owner, String stableId, AbstractCard card) {
        identities.put(card, stableId);
        actors.get(owner).player.hand.addToBottom(card);
    }

    private void addDraw(String owner, String stableId, AbstractCard card) {
        identities.put(card, stableId);
        actors.get(owner).player.drawPile.addToBottom(card);
    }

    private void refreshEnemyTargets() {
        int index = 0;
        for (String enemyId : enemies.keySet()) {
            if (allPlayersEnemyEffects) {
                enemyTargets.put(enemyId, "ALL");
            } else {
                Actor target = actorAt((round - 1 + index) % actors.size());
                if (!alive(target) && anyPlayerAlive()) {
                    target = firstLivingPlayer();
                }
                enemyTargets.put(enemyId, target.id);
            }
            index++;
        }
    }

    static byte[] cardPayload(String cardId) {
        return cardId.getBytes(StandardCharsets.UTF_8);
    }

    byte[] playPayload(String owner, String cardId, String targetId) {
        AbstractCard card = find(actors.get(owner).player.hand, cardId);
        if (card == null) {
            throw new IllegalArgumentException("Card not in hand: " + cardId + " (owner=" + owner + ")");
        }
        String resolvedTarget = card.target == AbstractCard.CardTarget.ENEMY ? (targetId == null ? "enemy/0" : targetId) : "";
        return new CardPlayInput(cardId, resolvedTarget).encode();
    }

    byte[] potionPayload(String owner, int slot, String targetId) {
        Actor actor = actors.get(owner);
        AbstractPotion potion = actor.player.potions.get(slot);
        String resolvedTarget = potion.targetRequired ? (targetId == null ? firstLivingEnemyId() : targetId) : "";
        return new PotionUseInput(slot, resolvedTarget).encode();
    }

    String findHandCardByCardId(String owner, String vanillaCardId) {
        for (AbstractCard card : actors.get(owner).player.hand.group) {
            if (vanillaCardId.equals(card.cardID)) {
                return identity(card);
            }
        }
        return null;
    }

    @Override
    public void start(long actionId, Command command) {
        if (active != null) {
            throw new IllegalStateException("Another action is currently running: " + active.actionId);
        }
        if (suspended.containsKey(actionId)) {
            throw new IllegalStateException("Action already suspended: " + actionId);
        }
        String intentType = command.getType();
        if ("START_BATTLE".equals(intentType)) {
            if (!usesStartBattle() || battleStarted || !"A".equals(command.getPlayerId())
                    || command.getPayload().length != 0) {
                throw new IllegalArgumentException("Invalid START_BATTLE command");
            }
            battleStarted = true;
            playerPhaseIndex = 0;
            active = new ActionContext(actionId, actorAt(0), "BATTLE_START", "APPLIED");
            lastOutcome = "APPLIED";
            prepareAllPlayersBattle();
            return;
        }
        if (!battleStarted) {
            throw new IllegalStateException("Battle has not started");
        }
        Actor owner = actors.get(command.getPlayerId());
        if (owner == null) {
            throw new IllegalArgumentException("Unknown player: " + command.getPlayerId());
        }
        if (suspendedByOwner(owner) != null) {
            throw new IllegalStateException("Player already has a suspended action: " + owner.id);
        }
        if ("PLAY_CARD".equals(intentType)) {
            CardPlayInput.decode(command.getPayload());
        } else if ("USE_POTION".equals(intentType)) {
            PotionUseInput.decode(command.getPayload());
        } else if (!"END_TURN".equals(intentType) || command.getPayload().length != 0) {
            throw new IllegalArgumentException("Invalid battle intent: " + intentType);
        }
        if (victory || defeat) {
            active = new ActionContext(actionId, owner, "CANCELLED", "CANCELLED_BATTLE_FINISHED");
            lastOutcome = active.lastOutcome;
            return;
        }
        if (!alive(owner)) {
            active = new ActionContext(actionId, owner, "CANCELLED", "CANCELLED_PLAYER_DEAD");
            lastOutcome = active.lastOutcome;
            return;
        }
        if ("END_TURN".equals(intentType)) {
            if (owner.ended) {
                throw new IllegalArgumentException("Player already ended turn: " + owner.id);
            }
            try (ActorScope ignored = new ActorScope(owner)) {
                if (!idle(owner)) {
                    throw new IllegalStateException("Owner is busy: " + owner.id);
                }
                room.applyEndOfTurnRelics();
                room.applyEndOfTurnPreCardPowers();
                owner.manager.addToBottom(new TriggerEndOfTurnOrbsAction());
                for (AbstractCard c : owner.player.hand.group) {
                    c.triggerOnEndOfTurnForPlayingCard();
                }
                owner.player.stance.onEndOfTurn();
                owner.player.applyEndOfTurnTriggers();
                owner.manager.addToBottom(new DiscardAtEndOfTurnAction());
            }
            owner.ended = true;
            active = new ActionContext(actionId, owner, "ENDING", "APPLIED");
            lastOutcome = "APPLIED";
            return;
        }
        if (owner.ended) {
            throw new IllegalArgumentException("Turn already ended for player: " + owner.id);
        }
        if ("USE_POTION".equals(intentType)) {
            PotionUseInput input = PotionUseInput.decode(command.getPayload());
            int slot = input.getSlot();
            if (slot < 0 || slot >= owner.player.potions.size()) {
                throw new IllegalArgumentException("Potion slot out of range: " + slot);
            }
            AbstractPotion potion = owner.player.potions.get(slot);
            if (potion == null || potion instanceof PotionSlot || !isVanillaPotion(potion)) {
                throw new IllegalArgumentException("Empty or unsupported potion slot: " + slot);
            }
            try (ActorScope ignored = new ActorScope(owner)) {
                if (!idle(owner)) {
                    throw new IllegalStateException("Owner has unfinished game actions: " + owner.id);
                }
                if (!potion.canUse()) {
                    throw new IllegalArgumentException("Potion cannot be used right now: " + potion.ID);
                }
                AbstractMonster target = null;
                if (potion.targetRequired) {
                    target = enemies.get(input.getTargetId());
                    if (target == null) {
                        throw new IllegalArgumentException("Unknown potion enemy target: " + input.getTargetId());
                    }
                    if (!monsterAlive(target)) {
                        active = new ActionContext(actionId, owner, "CANCELLED", "CANCELLED_TARGET_GONE");
                        lastOutcome = active.lastOutcome;
                        return;
                    }
                } else if (!input.getTargetId().isEmpty()) {
                    throw new IllegalArgumentException("Unexpected target for non-targeted potion");
                }
                potion.use(target);
                for (AbstractRelic relic : owner.player.relics) {
                    relic.onUsePotion();
                }
                owner.player.potions.set(slot, new PotionSlot(slot));
            }
            active = new ActionContext(actionId, owner, "PLAY", "APPLIED");
            lastOutcome = "APPLIED";
            return;
        }

        CardPlayInput input = CardPlayInput.decode(command.getPayload());
        AbstractCard card = find(owner.player.hand, input.getCardId());
        if (card == null || !isVanillaCard(card)) {
            throw new IllegalArgumentException("Unsupported card or card not in owner's hand: " + input.getCardId());
        }
        try (ActorScope ignored = new ActorScope(owner)) {
            if (!idle(owner)) {
                throw new IllegalStateException("Owner has unfinished game actions: " + owner.id);
            }
            AbstractMonster target = enemies.get(input.getTargetId());
            if (card.target == AbstractCard.CardTarget.ENEMY) {
                if (target == null) {
                    throw new IllegalArgumentException("Unknown enemy target: " + input.getTargetId());
                }
                if (!monsterAlive(target)) {
                    active = new ActionContext(actionId, owner, "CANCELLED", "CANCELLED_TARGET_GONE");
                    lastOutcome = active.lastOutcome;
                    return;
                }
            } else if (!input.getTargetId().isEmpty()) {
                throw new IllegalArgumentException("Unexpected target for this card");
            }
            owner.player.hand.applyPowers();
            card.calculateCardDamage(target);
            if (!card.canUse(owner.player, target)) {
                throw new IllegalArgumentException("Illegal card use: " + input.getCardId());
            }
            owner.manager.cardQueue.add(new CardQueueItem(card, target));
        }
        active = new ActionContext(actionId, owner, "PLAY", "APPLIED");
        lastOutcome = "APPLIED";
    }

    private void prepareAllPlayersBattle() {
        for (int i = 0; i < actors.size(); i++) {
            prepareSinglePlayerBattle(i);
        }
        active.executionActor = actorAt(0);
        active.phase = "BATTLE_START";
    }

    private void prepareSinglePlayerBattle(int index) {
        Actor actor = actorAt(index);
        active.executionActor = actor;
        try (ActorScope ignored = new ActorScope(actor)) {
            MonsterGroup shared = room.monsters;
            if (index > 0) {
                room.monsters = new MonsterGroup(new AbstractMonster[0]);
            }
            try {
                actor.player.preBattlePrep();
                if (index == 0) {
                    monsterPreparations++;
                    if (initialRunRng != null) {
                        java.util.Set<AbstractGameAction> preActions = snapshotActionSet(actor.manager.actions);
                        for (AbstractMonster monster : enemies.values()) {
                            monster.usePreBattleAction();
                        }
                        if (allPlayersEnemyEffects) {
                            fanOutMonsterPlayerActions(actor, preActions, false);
                        }
                    }
                }
            } finally {
                room.monsters = shared;
            }
            for (AbstractCard card : actor.player.drawPile.group) {
                String id = actor.deckIdentities.get(card.uuid);
                if (id == null) {
                    throw new IllegalStateException("Unmapped native deck clone: " + card.cardID);
                }
                identities.put(card, id);
            }
            actor.manager.addToBottom(new GainEnergyAndEnableControlsAction(actor.player.energy.energyMaster));
            actor.player.applyStartOfCombatPreDrawLogic();
            actor.manager.addToBottom(new DrawCardAction(actor.player, actor.player.gameHandSize));
            actor.player.applyStartOfCombatLogic();
            actor.player.applyStartOfTurnRelics();
            actor.player.applyStartOfTurnPostDrawRelics();
            actor.player.applyStartOfTurnCards();
            actor.player.applyStartOfTurnPowers();
            actor.player.applyStartOfTurnOrbs();
        }
    }

    @Override
    public AsyncActionAdapter.Progress poll() {
        if (active == null) {
            throw new IllegalStateException("No running action");
        }
        if (active.lastOutcome.startsWith("CANCELLED_")) {
            active.readyToComplete = true;
            return AsyncActionAdapter.Progress.complete();
        }
        if (active.readyToComplete) {
            return AsyncActionAdapter.Progress.complete();
        }
        // Simultaneous parallel execution across ALL players during dealing AND all-players enemy effects!
        if ("BATTLE_START".equals(active.phase) || "START_PLAYERS".equals(active.phase)
                || (allPlayersEnemyEffects && ("MONSTER_START".equals(active.phase) || "MONSTER".equals(active.phase)))) {
            boolean allIdle = true;
            for (int i = 0; i < actors.size(); i++) {
                Actor a = actorAt(i);
                try (ActorScope ignored = new ActorScope(a)) {
                    if (AbstractDungeon.isScreenUp) {
                        active.executionActor = a;
                        return pendingChoice();
                    }
                    if (!idle(a)) {
                        a.manager.update();
                        updateCardEffects(a);
                        a.souls.update();
                        if (AbstractDungeon.isScreenUp) {
                            active.executionActor = a;
                            return pendingChoice();
                        }
                        if (!idle(a)) {
                            allIdle = false;
                        }
                    }
                }
            }
            if (!allIdle) {
                return AsyncActionAdapter.Progress.running();
            }
            return advanceTurn();
        }
        Actor scopeActor = active.executionActor;
        try (ActorScope ignored = new ActorScope(scopeActor)) {
            if (AbstractDungeon.isScreenUp) {
                return pendingChoice();
            }
            java.util.Set<AbstractGameAction> preActions = allPlayersEnemyEffects
                    ? snapshotActionSet(scopeActor.manager.actions) : null;
            scopeActor.manager.update();
            if (allPlayersEnemyEffects) {
                fanOutDeadMonsterPowers(scopeActor, preActions);
            }
            updateCardEffects(scopeActor);
            scopeActor.souls.update();
            if (AbstractDungeon.isScreenUp) {
                return pendingChoice();
            }
            if (!idle(scopeActor)) {
                return AsyncActionAdapter.Progress.running();
            }
        }
        return advanceTurn();
    }

    @Override
    public void suspend(long actionId) {
        if (active == null || active.actionId != actionId || !active.choiceWaiting) {
            throw new IllegalStateException("Cannot suspend action outside choice boundary: " + actionId);
        }
        if (!active.owner.screenUp || !isSupportedChoiceScreen(active.owner.screen)) {
            throw new IllegalStateException("Suspended actor is missing native choice screen: " + active.owner.id);
        }
        active.suspended = true;
        suspended.put(actionId, active);
        active = null;
    }

    @Override
    public void resume(long actionId, PlayerChoice choice) {
        if (active != null) {
            throw new IllegalStateException("Cannot resume while another action is running: " + active.actionId);
        }
        ActionContext ctx = suspended.remove(actionId);
        if (ctx == null || !ctx.suspended || !ctx.choiceWaiting) {
            throw new IllegalStateException("Action is not suspended: " + actionId);
        }
        if (choice == null || choice.getActionSequence() != actionId || choice.getChoiceId() != ctx.choiceId
                || !ctx.choiceOwner.equals(choice.getPlayerId())) {
            throw new IllegalArgumentException("Choice does not match suspended action");
        }
        Actor owner = ctx.owner;
        String raw = decodeChoiceString(choice.getPayload());
        try (ActorScope ignored = new ActorScope(owner)) {
            if (!AbstractDungeon.isScreenUp || !isSupportedChoiceScreen(AbstractDungeon.screen)) {
                throw new IllegalStateException("Supported choice screen is not open for resumed action");
            }
            if (AbstractDungeon.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
                List<AbstractCard> chosen = resolveCardChoices(owner.player.hand, raw);
                int handSize = owner.player.hand.size();
                int req = owner.selection.numCardsToSelect;
                boolean anyNum = handAnyNumber(owner.selection);
                boolean optional = owner.selection.canPickZero || anyNum;
                int max = (anyNum && req <= 0) ? handSize : Math.min(Math.max(1, req), handSize);
                int min = optional ? 0 : Math.min(req, handSize);
                if (owner.selection.upTo) { min = owner.selection.canPickZero ? 0 : Math.min(1, max); }
                if (chosen.size() < min || chosen.size() > max) {
                    throw new IllegalArgumentException("HAND_SELECT choice count out of bounds: " + chosen.size()
                            + " (expected " + min + ".." + max + ")");
                }
                owner.selection.selectedCards.clear();
                for (AbstractCard c : chosen) {
                    owner.player.hand.removeCard(c);
                    owner.selection.selectedCards.addToBottom(c);
                }
                owner.selection.numSelected = chosen.size();
                owner.selection.wereCardsRetrieved = false;
            } else if (AbstractDungeon.screen == AbstractDungeon.CurrentScreen.GRID) {
                CardGroup group = owner.gridSelect.targetGroup;
                if (group == null) { throw new IllegalStateException("GridCardSelectScreen has null targetGroup"); }
                List<AbstractCard> chosen = resolveCardChoices(group, raw);
                int numCards = gridNumCards(owner.gridSelect);
                int limit = numCards < 0 ? group.size() : Math.min(numCards, group.size());
                int min = owner.gridSelect.anyNumber ? 0 : limit;
                if (chosen.size() < min || chosen.size() > limit) {
                    throw new IllegalArgumentException("GRID choice count out of bounds: " + chosen.size()
                            + " (expected " + min + ".." + limit + ")");
                }
                owner.gridSelect.selectedCards.clear();
                owner.gridSelect.selectedCards.addAll(chosen);
            } else if (AbstractDungeon.screen == AbstractDungeon.CurrentScreen.CARD_REWARD) {
                boolean isChooseOne = cardRewardBool(owner.cardReward, "chooseOne");
                boolean isDiscovery = cardRewardBool(owner.cardReward, "discovery");
                boolean isCodex = cardRewardBool(owner.cardReward, "codex");
                boolean isSkippable = cardRewardBool(owner.cardReward, "skippable");
                if ("SKIP".equals(raw) || "NONE".equals(raw)) {
                    if (!isSkippable) { throw new IllegalArgumentException("CARD_REWARD is not skippable"); }
                } else {
                    int idx;
                    try { idx = Integer.parseInt(raw); }
                    catch (NumberFormatException nfe) { throw new IllegalArgumentException("Invalid CARD_REWARD index: " + raw); }
                    if (owner.cardReward.rewardGroup == null || idx < 0 || idx >= owner.cardReward.rewardGroup.size()) {
                        throw new IllegalArgumentException("CARD_REWARD index out of range: " + idx);
                    }
                    AbstractCard chosen = owner.cardReward.rewardGroup.get(idx);
                    if (isChooseOne) {
                        chosen.onChoseThisOption();
                    } else if (isDiscovery) {
                        owner.cardReward.discoveryCard = chosen;
                    } else if (isCodex) {
                        owner.cardReward.codexCard = chosen;
                    } else {
                        throw new IllegalStateException("Unsupported CARD_REWARD mode");
                    }
                }
            }
            AbstractDungeon.isScreenUp = false;
            AbstractDungeon.screen = AbstractDungeon.CurrentScreen.NONE;
            owner.overlay.hideBlackScreen();
        }
        ctx.suspended = false;
        ctx.choiceWaiting = false;
        ctx.choiceConsumed = true;
        ctx.executionActor = owner;
        active = ctx;
    }

    private static boolean isSupportedChoiceScreen(AbstractDungeon.CurrentScreen s) {
        return s == AbstractDungeon.CurrentScreen.HAND_SELECT
                || s == AbstractDungeon.CurrentScreen.GRID
                || s == AbstractDungeon.CurrentScreen.CARD_REWARD;
    }

    private List<AbstractCard> resolveCardChoices(CardGroup group, String raw) {
        List<AbstractCard> result = new ArrayList<AbstractCard>();
        if (raw.isEmpty() || "NONE".equals(raw)) {
            return result;
        }
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (String id : raw.split(",", -1)) {
            if (!seen.add(id)) {
                throw new IllegalArgumentException("Duplicate card choice: " + id);
            }
            AbstractCard card = find(group, id);
            if (card == null) {
                throw new IllegalArgumentException("Selected card not in choice group: " + id);
            }
            result.add(card);
        }
        return result;
    }

    private static boolean handAnyNumber(HandCardSelectScreen screen) {
        try { return field(HandCardSelectScreen.class, "anyNumber").getBoolean(screen); }
        catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    private static void setHandAnyNumber(HandCardSelectScreen screen, boolean value) {
        try { field(HandCardSelectScreen.class, "anyNumber").setBoolean(screen, value); }
        catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    private static int gridNumCards(GridCardSelectScreen screen) {
        try { return field(GridCardSelectScreen.class, "numCards").getInt(screen); }
        catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    private static boolean cardRewardBool(CardRewardScreen screen, String name) {
        try { return field(CardRewardScreen.class, name).getBoolean(screen); }
        catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    @Override
    public void finish(long actionId) {
        if (active == null || active.actionId != actionId || !active.readyToComplete) {
            throw new IllegalStateException("Action is not at a completion boundary: " + actionId);
        }
        lastCompletedAction = actionId;
        lastOutcome = active.lastOutcome;
        active = null;
    }

    @Override
    public void cancelAll() {
        if (active != null) {
            throw new IllegalStateException("Cannot cancelAll while an action is running");
        }
        for (ActionContext ctx : suspended.values()) {
            clearActorNativeWork(ctx.owner);
        }
        suspended.clear();
    }

    private void clearActorNativeWork(Actor actor) {
        try (ActorScope ignored = new ActorScope(actor)) {
            actor.manager.currentAction = null;
            actor.manager.actions.clear();
            actor.manager.preTurnActions.clear();
            actor.manager.cardQueue.clear();
            actor.manager.monsterQueue.clear();
            actor.manager.usingCard = false;
            actor.manager.phase = GameActionManager.Phase.WAITING_ON_USER;
            actor.player.cardInUse = null;
            actor.selection.selectedCards.clear();
            actor.selection.numCardsToSelect = 0;
            actor.selection.numSelected = 0;
            actor.selection.upTo = false;
            actor.selection.canPickZero = false;
            setHandAnyNumber(actor.selection, false);
            actor.selection.wereCardsRetrieved = true;
            actor.gridSelect.selectedCards.clear();
            actor.gridSelect.targetGroup = null;
            actor.gridSelect.anyNumber = false;
            actor.cardReward.discoveryCard = null;
            actor.cardReward.codexCard = null;
            actor.cardReward.reset();
            actor.souls = new SoulGroup();
            room.souls = actor.souls;
            actor.effectList.clear();
            actor.effectsQueue.clear();
            actor.topLevelEffects.clear();
            actor.topLevelEffectsQueue.clear();
            AbstractDungeon.isScreenUp = false;
            AbstractDungeon.screen = AbstractDungeon.CurrentScreen.NONE;
            actor.overlay.hideBlackScreen();
        }
    }

    private AsyncActionAdapter.Progress pendingChoice() {
        registerGeneratedCards(active.actionId);
        Actor owner = active.owner;
        if (active.executionActor != owner || !isSupportedChoiceScreen(AbstractDungeon.screen)) {
            throw new IllegalStateException("Unsupported choice screen: " + AbstractDungeon.screen);
        }
        if (AbstractDungeon.screen == AbstractDungeon.CurrentScreen.CARD_REWARD) {
            boolean ok = cardRewardBool(owner.cardReward, "chooseOne")
                    || cardRewardBool(owner.cardReward, "discovery")
                    || cardRewardBool(owner.cardReward, "codex");
            if (!ok) {
                throw new IllegalStateException("Unsupported non-combat CARD_REWARD screen");
            }
        }
        if (!active.choiceWaiting) {
            active.choiceId++;
            active.choiceOwner = owner.id;
            active.choiceWaiting = true;
        }
        return AsyncActionAdapter.Progress.waitingForChoice(active.choiceOwner, active.choiceId);
    }

    private void syncDynamicMonsters() {
        if (room.monsters == null) { return; }
        for (AbstractMonster m : new ArrayList<AbstractMonster>(room.monsters.monsters)) {
            if (!enemies.containsValue(m)) {
                String id = "enemy/spawn/" + (++spawnedMonsters);
                enemies.put(id, m);
                Actor target = actorAt((round - 1 + enemies.size()) % actors.size());
                if (!alive(target) && anyPlayerAlive()) { target = firstLivingPlayer(); }
                if (allPlayersEnemyEffects) {
                    enemyTargets.put(id, "ALL");
                } else {
                    enemyTargets.put(id, target.id);
                }
                if (m.intent == null || m.intent == AbstractMonster.Intent.DEBUG) {
                    try (ActorScope ignored = new ActorScope(target)) {
                        m.rollMove();
                        m.createIntent();
                    }
                }
            }
        }
    }

    private AsyncActionAdapter.Progress advanceTurn() {
        syncDynamicMonsters();
        registerGeneratedCards(active.actionId);
        if ("PLAY".equals(active.phase) && active.owner.player.isEndingTurn && !active.owner.ended) {
            active.owner.player.isEndingTurn = false;
            active.owner.ended = true;
            active.phase = "ENDING";
        }
        if ("BATTLE_START".equals(active.phase)) {
            playerPhaseIndex = 0;
            active.phase = "PLAY";
            active.readyToComplete = true;
            return AsyncActionAdapter.Progress.complete();
        }
        if ("VICTORY_HOOKS".equals(active.phase)) {
            if (++playerPhaseIndex < actors.size()) {
                runVictoryHook();
                return AsyncActionAdapter.Progress.running();
            }
            playerPhaseIndex = 0;
            victory = true;
            active.phase = "VICTORY";
            active.readyToComplete = true;
            return AsyncActionAdapter.Progress.complete();
        }
        if (!anyPlayerAlive()) {
            defeat = true;
            active.phase = "DEFEAT";
            active.readyToComplete = true;
            return AsyncActionAdapter.Progress.complete();
        }
        for (Actor actor : actors.values()) {
            if (!alive(actor)) {
                actor.ended = true;
            }
        }
        if (allEnemiesDefeated()) {
            reviveBeforeVictory();
            if (runBacked && suspended.isEmpty()) {
                playerPhaseIndex = 0;
                runVictoryHook();
                return AsyncActionAdapter.Progress.running();
            }
            victory = true;
            active.phase = "VICTORY";
            active.readyToComplete = true;
            return AsyncActionAdapter.Progress.complete();
        }
        if ("ENDING".equals(active.phase) && livingPlayersEnded()) {
            if (!suspended.isEmpty()) {
                throw new IllegalStateException("Cannot start enemy turn while players have suspended actions");
            }
            if (room.skipMonsterTurn) {
                room.skipMonsterTurn = false;
                active.executionActor = firstLivingPlayer();
                active.phase = "MONSTERS_END";
                return AsyncActionAdapter.Progress.running();
            }
            enemyTurnIndex = 0;
            enemyTurnLimit = enemies.size();
            return startNextMonster();
        }
        if ("MONSTER_START".equals(active.phase)) {
            AbstractMonster monster = monsterAt(enemyTurnIndex);
            if (!monsterActiveInTurn(monster)) {
                enemyTurnIndex++;
                return startNextMonster();
            }
            try (ActorScope ignored = new ActorScope(active.executionActor)) {
                java.util.Set<AbstractGameAction> preActions = allPlayersEnemyEffects
                        ? snapshotActionSet(active.executionActor.manager.actions) : null;
                monster.applyPowers();
                monster.takeTurn();
                monster.applyTurnPowers();
                if (allPlayersEnemyEffects) {
                    fanOutMonsterPlayerActions(active.executionActor, preActions, false);
                }
            }
            active.phase = "MONSTER";
            return AsyncActionAdapter.Progress.running();
        }
        if ("MONSTER".equals(active.phase)) {
            if (allPlayersEnemyEffects) {
                int totalLost = 0;
                for (Actor a : actors.values()) {
                    Integer before = beforeEnemyBlocks.get(a.id);
                    if (before != null) {
                        totalLost += Math.max(0, before.intValue() - a.player.currentBlock);
                    }
                }
                lastEnemyBlockLoss = totalLost;
            } else {
                lastEnemyBlockLoss = beforeEnemyBlock - active.executionActor.player.currentBlock;
            }
            syncDynamicMonsters();
            try (ActorScope ignored = new ActorScope(active.executionActor)) {
                AbstractMonster m = monsterAt(enemyTurnIndex);
                if (monsterAlive(m)) { m.createIntent(); }
            }
            enemyTurnIndex++;
            return startNextMonster();
        }
        if ("MONSTERS_END".equals(active.phase)) {
            playerPhaseIndex = 0;
            return endPlayerRound();
        }
        if ("ROUND_PLAYERS".equals(active.phase)) {
            if (++playerPhaseIndex < actors.size()) {
                return endPlayerRound();
            }
            playerPhaseIndex = 0;
            startAllPlayersTurn();
            active.phase = "START_PLAYERS";
            return AsyncActionAdapter.Progress.running();
        }
        if ("START_PLAYERS".equals(active.phase)) {
            round++;
            playerPhaseIndex = 0;
            for (Actor actor : actors.values()) {
                actor.ended = !alive(actor);
            }
            refreshEnemyTargets();
        }
        active.phase = "PLAY";
        active.readyToComplete = true;
        return AsyncActionAdapter.Progress.complete();
    }

    private AsyncActionAdapter.Progress startNextMonster() {
        List<String> enemyIdList = new ArrayList<String>(enemies.keySet());
        while (enemyTurnIndex < enemyTurnLimit && enemyTurnIndex < enemyIdList.size()) {
            String enemyId = enemyIdList.get(enemyTurnIndex);
            AbstractMonster monster = enemies.get(enemyId);
            if (!monsterActiveInTurn(monster)) {
                enemyTurnIndex++;
                continue;
            }
            Actor target;
            if (allPlayersEnemyEffects) {
                target = firstLivingPlayer();
                enemyTargets.put(enemyId, "ALL");
                lastEnemyTarget = "ALL";
                beforeEnemyBlocks.clear();
                for (Actor a : actors.values()) {
                    beforeEnemyBlocks.put(a.id, Integer.valueOf(a.player.currentBlock));
                }
            } else {
                String intendedId = enemyTargets.get(enemyId);
                target = intendedId == null ? actorAt((round - 1 + enemyTurnIndex) % actors.size()) : actors.get(intendedId);
                if (target == null || !alive(target)) {
                    target = firstLivingPlayer();
                    enemyTargets.put(enemyId, target.id);
                }
                lastEnemyTarget = target.id;
            }
            active.executionActor = target;
            beforeEnemyBlock = target.player.currentBlock;
            try (ActorScope ignored = new ActorScope(target)) {
                java.util.Set<AbstractGameAction> preActions = allPlayersEnemyEffects
                        ? snapshotActionSet(target.manager.actions) : null;
                if (!monster.hasPower("Barricade")) {
                    monster.loseBlock();
                }
                monster.applyStartOfTurnPowers();
                if (allPlayersEnemyEffects) {
                    fanOutMonsterPlayerActions(target, preActions, false);
                }
            }
            active.phase = "MONSTER_START";
            return AsyncActionAdapter.Progress.running();
        }
        active.executionActor = firstLivingPlayer();
        try (ActorScope ignored = new ActorScope(active.executionActor)) {
            for (AbstractMonster monster : enemies.values()) {
                if (monsterAlive(monster)) {
                    monster.applyEndOfTurnTriggers();
                    for (AbstractPower power : monster.powers) {
                        power.atEndOfRound();
                    }
                }
            }
        }
        active.phase = "MONSTERS_END";
        return AsyncActionAdapter.Progress.running();
    }

    private static java.util.Set<AbstractGameAction> snapshotActionSet(List<AbstractGameAction> actions) {
        java.util.Set<AbstractGameAction> set = java.util.Collections.newSetFromMap(
                new IdentityHashMap<AbstractGameAction, Boolean>());
        set.addAll(actions);
        return set;
    }

    /**
     * Fans out newly enqueued death-triggered monster debuffs (e.g., FungiBeast's SporeCloudPower)
     * to every other living player without duplicating per-card-play taxes (Beat of Death / Sharp Hide).
     */
    private void fanOutDeadMonsterPowers(Actor primary, java.util.Set<AbstractGameAction> preActions) {
        if (actors.size() <= 1 || preActions == null) { return; }
        List<AbstractGameAction> snapshot = new ArrayList<AbstractGameAction>(primary.manager.actions);
        for (AbstractGameAction act : snapshot) {
            if (preActions.contains(act)) { continue; }
            if (act instanceof com.megacrit.cardcrawl.actions.common.ApplyPowerAction
                    && act.target == primary.player
                    && act.source instanceof AbstractMonster
                    && (act.source.isDead || act.source.isDying)) {
                cloneAndEnqueueForOtherPlayers(primary, act, true);
            }
        }
    }

    /**
     * Fans out every player-targeting action emitted by a monster's move, pre-battle action,
     * or turn power (attacks, HP loss, debuffs, status/curse cards, Burn upgrades, power removal)
     * to ALL other living players, while keeping monster self-effects (block, buffs, summons,
     * splits, RollMoveAction, SFX/VFX) strictly single-instance on primary.
     */
    private void fanOutMonsterPlayerActions(Actor primary, java.util.Set<AbstractGameAction> preActions, boolean addToTop) {
        if (actors.size() <= 1 || preActions == null) { return; }
        List<AbstractGameAction> snapshot = new ArrayList<AbstractGameAction>(primary.manager.actions);
        for (AbstractGameAction act : snapshot) {
            if (preActions.contains(act)) { continue; }
            cloneAndEnqueueForOtherPlayers(primary, act, addToTop);
        }
    }

    private void cloneAndEnqueueForOtherPlayers(Actor primary, AbstractGameAction act, boolean addToTop) {
        if (!isPlayerTargetingMonsterAction(primary, act)) {
            return;
        }
        for (Actor other : actors.values()) {
            if (other == primary || !alive(other)) { continue; }
            try (ActorScope ignored = new ActorScope(other)) {
                AbstractGameAction cloned = cloneMonsterActionForPlayer(act, other.player);
                if (cloned != null) {
                    if (addToTop) {
                        other.manager.addToTop(cloned);
                    } else {
                        other.manager.addToBottom(cloned);
                    }
                }
            }
        }
    }

    private static boolean isPlayerTargetingMonsterAction(Actor primary, AbstractGameAction act) {
        if (act instanceof com.megacrit.cardcrawl.actions.common.DamageAction
                || act instanceof com.megacrit.cardcrawl.actions.unique.VampireDamageAction
                || act instanceof com.megacrit.cardcrawl.actions.common.LoseHPAction
                || act instanceof com.megacrit.cardcrawl.actions.common.ApplyPowerAction
                || act instanceof com.megacrit.cardcrawl.actions.common.RemoveSpecificPowerAction) {
            return act.target == primary.player;
        }
        return act instanceof com.megacrit.cardcrawl.actions.unique.BurnIncreaseAction
                || act instanceof com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAction
                || act instanceof com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAndDeckAction
                || act instanceof com.megacrit.cardcrawl.actions.common.MakeTempCardInDrawPileAction
                || act instanceof com.megacrit.cardcrawl.actions.unique.AddCardToDeckAction;
    }

    private static com.megacrit.cardcrawl.cards.DamageInfo cloneDamageInfoForPlayer(
            com.megacrit.cardcrawl.cards.DamageInfo orig, AbstractPlayer targetPlayer) {
        com.megacrit.cardcrawl.cards.DamageInfo fresh = new com.megacrit.cardcrawl.cards.DamageInfo(
                orig.owner, orig.base, orig.type);
        fresh.name = orig.name;
        if (orig.owner != null && orig.type == com.megacrit.cardcrawl.cards.DamageInfo.DamageType.NORMAL) {
            fresh.applyPowers(orig.owner, targetPlayer);
        } else {
            fresh.output = orig.output;
        }
        return fresh;
    }

    private static AbstractGameAction cloneMonsterActionForPlayer(AbstractGameAction act, AbstractPlayer targetPlayer) {
        try {
            if (act instanceof com.megacrit.cardcrawl.actions.common.DamageAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.common.DamageAction.class;
                com.megacrit.cardcrawl.cards.DamageInfo origInfo =
                        (com.megacrit.cardcrawl.cards.DamageInfo) field(cls, "info").get(act);
                int goldAmount = field(cls, "goldAmount").getInt(act);
                boolean skipWait = field(cls, "skipWait").getBoolean(act);
                boolean muteSfx = field(cls, "muteSfx").getBoolean(act);
                com.megacrit.cardcrawl.cards.DamageInfo fresh = cloneDamageInfoForPlayer(origInfo, targetPlayer);
                com.megacrit.cardcrawl.actions.common.DamageAction copy =
                        new com.megacrit.cardcrawl.actions.common.DamageAction(targetPlayer, fresh, act.attackEffect, skipWait);
                field(cls, "goldAmount").setInt(copy, goldAmount);
                field(cls, "muteSfx").setBoolean(copy, muteSfx);
                return copy;
            }
            if (act instanceof com.megacrit.cardcrawl.actions.unique.VampireDamageAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.unique.VampireDamageAction.class;
                com.megacrit.cardcrawl.cards.DamageInfo origInfo =
                        (com.megacrit.cardcrawl.cards.DamageInfo) field(cls, "info").get(act);
                com.megacrit.cardcrawl.cards.DamageInfo fresh = cloneDamageInfoForPlayer(origInfo, targetPlayer);
                return new com.megacrit.cardcrawl.actions.unique.VampireDamageAction(targetPlayer, fresh, act.attackEffect);
            }
            if (act instanceof com.megacrit.cardcrawl.actions.common.LoseHPAction) {
                return new com.megacrit.cardcrawl.actions.common.LoseHPAction(
                        targetPlayer, act.source, act.amount, act.attackEffect);
            }
            if (act instanceof com.megacrit.cardcrawl.actions.common.ApplyPowerAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.common.ApplyPowerAction.class;
                AbstractPower srcPower = (AbstractPower) field(cls, "powerToApply").get(act);
                if (srcPower == null) { return null; }
                AbstractPower clonedPower = clonePowerForPlayer(srcPower, targetPlayer, act.source);
                return new com.megacrit.cardcrawl.actions.common.ApplyPowerAction(
                        targetPlayer, act.source, clonedPower, act.amount, Settings.FAST_MODE, act.attackEffect);
            }
            if (act instanceof com.megacrit.cardcrawl.actions.common.RemoveSpecificPowerAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.common.RemoveSpecificPowerAction.class;
                String name = (String) field(cls, "powerToRemove").get(act);
                if (name != null) {
                    return new com.megacrit.cardcrawl.actions.common.RemoveSpecificPowerAction(
                            targetPlayer, act.source, name);
                }
                AbstractPower inst = (AbstractPower) field(cls, "powerInstance").get(act);
                if (inst != null && inst.ID != null) {
                    return new com.megacrit.cardcrawl.actions.common.RemoveSpecificPowerAction(
                            targetPlayer, act.source, inst.ID);
                }
                return null;
            }
            if (act instanceof com.megacrit.cardcrawl.actions.unique.BurnIncreaseAction) {
                return new com.megacrit.cardcrawl.actions.unique.BurnIncreaseAction();
            }
            if (act instanceof com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAction.class;
                AbstractCard c = (AbstractCard) field(cls, "c").get(act);
                int numCards = field(cls, "numCards").getInt(act);
                return new com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAction(
                        c.makeStatEquivalentCopy(), numCards);
            }
            if (act instanceof com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAndDeckAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAndDeckAction.class;
                AbstractCard c = (AbstractCard) field(cls, "cardToMake").get(act);
                return new com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAndDeckAction(
                        c.makeStatEquivalentCopy());
            }
            if (act instanceof com.megacrit.cardcrawl.actions.common.MakeTempCardInDrawPileAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.common.MakeTempCardInDrawPileAction.class;
                AbstractCard c = (AbstractCard) field(cls, "cardToMake").get(act);
                boolean randomSpot = field(cls, "randomSpot").getBoolean(act);
                boolean autoPosition = field(cls, "autoPosition").getBoolean(act);
                boolean toBottom = field(cls, "toBottom").getBoolean(act);
                float x = field(cls, "x").getFloat(act);
                float y = field(cls, "y").getFloat(act);
                return new com.megacrit.cardcrawl.actions.common.MakeTempCardInDrawPileAction(
                        c.makeStatEquivalentCopy(), act.amount, randomSpot, autoPosition, toBottom, x, y);
            }
            if (act instanceof com.megacrit.cardcrawl.actions.unique.AddCardToDeckAction) {
                Class<?> cls = com.megacrit.cardcrawl.actions.unique.AddCardToDeckAction.class;
                AbstractCard c = (AbstractCard) field(cls, "cardToObtain").get(act);
                return new com.megacrit.cardcrawl.actions.unique.AddCardToDeckAction(
                        c.makeStatEquivalentCopy());
            }
            return null;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to fan out monster action " + act.getClass().getName(), e);
        }
    }

    private static AbstractPower clonePowerForPlayer(
            AbstractPower src, AbstractPlayer targetPlayer, com.megacrit.cardcrawl.core.AbstractCreature source) {
        if (src instanceof com.megacrit.cardcrawl.powers.VulnerablePower) {
            boolean justApplied = readBoolField(src, "justApplied", true);
            return new com.megacrit.cardcrawl.powers.VulnerablePower(targetPlayer, src.amount, justApplied);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.WeakPower) {
            boolean justApplied = readBoolField(src, "justApplied", true);
            return new com.megacrit.cardcrawl.powers.WeakPower(targetPlayer, src.amount, justApplied);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.FrailPower) {
            boolean justApplied = readBoolField(src, "justApplied", true);
            return new com.megacrit.cardcrawl.powers.FrailPower(targetPlayer, src.amount, justApplied);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.ConstrictedPower) {
            return new com.megacrit.cardcrawl.powers.ConstrictedPower(targetPlayer, source, src.amount);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.ConfusionPower) {
            return new com.megacrit.cardcrawl.powers.ConfusionPower(targetPlayer);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.DexterityPower) {
            return new com.megacrit.cardcrawl.powers.DexterityPower(targetPlayer, src.amount);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.DrawReductionPower) {
            return new com.megacrit.cardcrawl.powers.DrawReductionPower(targetPlayer, src.amount);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.EntanglePower) {
            return new com.megacrit.cardcrawl.powers.EntanglePower(targetPlayer);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.FocusPower) {
            return new com.megacrit.cardcrawl.powers.FocusPower(targetPlayer, src.amount);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.HexPower) {
            return new com.megacrit.cardcrawl.powers.HexPower(targetPlayer, src.amount);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.StrengthPower) {
            return new com.megacrit.cardcrawl.powers.StrengthPower(targetPlayer, src.amount);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.SurroundedPower) {
            return new com.megacrit.cardcrawl.powers.SurroundedPower(targetPlayer);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.PoisonPower) {
            return new com.megacrit.cardcrawl.powers.PoisonPower(targetPlayer, source, src.amount);
        }
        if (src instanceof com.megacrit.cardcrawl.powers.NoDrawPower) {
            return new com.megacrit.cardcrawl.powers.NoDrawPower(targetPlayer);
        }
        // Generic fallback for any other vanilla power with (AbstractCreature, int) or (AbstractCreature) ctor
        try {
            java.lang.reflect.Constructor<? extends AbstractPower> ctor = src.getClass().getConstructor(
                    com.megacrit.cardcrawl.core.AbstractCreature.class, int.class);
            return ctor.newInstance(targetPlayer, Integer.valueOf(src.amount));
        } catch (ReflectiveOperationException ignored) { }
        try {
            java.lang.reflect.Constructor<? extends AbstractPower> ctor = src.getClass().getConstructor(
                    com.megacrit.cardcrawl.core.AbstractCreature.class);
            return ctor.newInstance(targetPlayer);
        } catch (ReflectiveOperationException err) {
            throw new IllegalStateException("Unsupported monster-applied player power for fan-out: "
                    + src.getClass().getName(), err);
        }
    }

    private static boolean readBoolField(Object obj, String name, boolean fallback) {
        try {
            return field(obj.getClass(), name).getBoolean(obj);
        } catch (RuntimeException ignored) {
            return fallback;
        } catch (IllegalAccessException ignored) {
            return fallback;
        }
    }

    private AsyncActionAdapter.Progress endPlayerRound() {
        active.executionActor = actorAt(playerPhaseIndex);
        if (alive(active.executionActor)) {
            try (ActorScope ignored = new ActorScope(active.executionActor)) {
                for (AbstractPower power : active.executionActor.player.powers) {
                    power.atEndOfRound();
                }
            }
        }
        active.phase = "ROUND_PLAYERS";
        return AsyncActionAdapter.Progress.running();
    }

    private void startAllPlayersTurn() {
        for (int i = 0; i < actors.size(); i++) {
            startTurn(actorAt(i));
        }
        active.executionActor = firstLivingPlayer();
    }

    private void startTurn(Actor actor) {
        active.executionActor = actor;
        if (!alive(actor)) {
            return;
        }
        try (ActorScope ignored = new ActorScope(actor)) {
            actor.player.cardsPlayedThisTurn = 0;
            actor.manager.cardsPlayedThisTurn.clear();
            actor.manager.orbsChanneledThisTurn.clear();
            GameActionManager.turn++;
            GameActionManager.totalDiscardedThisTurn = 0;
            GameActionManager.damageReceivedThisTurn = 0;
            actor.player.applyStartOfTurnRelics();
            actor.player.applyStartOfTurnPreDrawCards();
            actor.player.applyStartOfTurnCards();
            actor.player.applyStartOfTurnPowers();
            actor.player.applyStartOfTurnOrbs();
            actor.player.loseBlock();
            actor.player.energy.recharge();
            int drawCount = usesStartBattle() ? actor.player.gameHandSize : 2;
            // Pre-shuffle discard pile underneath remaining drawPile in canonical roster order
            // so parallel DrawCardAction frames never race on shared shuffleRng across different FPS!
            if (actor.player.drawPile.size() < drawCount && !actor.player.discardPile.isEmpty()) {
                for (AbstractRelic r : actor.player.relics) {
                    r.onShuffle();
                }
                actor.player.discardPile.shuffle(AbstractDungeon.shuffleRng);
                ArrayList<AbstractCard> shuffled = new ArrayList<AbstractCard>(actor.player.discardPile.group);
                actor.player.discardPile.clear();
                for (AbstractCard c : shuffled) {
                    c.unhover();
                    c.lighten(true);
                    c.setAngle(0.0f);
                    c.drawScale = 0.12f;
                    c.targetDrawScale = 0.75f;
                    actor.player.drawPile.addToBottom(c);
                }
            }
            actor.manager.addToBottom(new DrawCardAction(actor.player, drawCount, false));
            actor.player.applyStartOfTurnPostDrawRelics();
            actor.player.applyStartOfTurnPostDrawPowers();
        }
    }

    private void runVictoryHook() {
        Actor actor = actorAt(playerPhaseIndex);
        active.executionActor = actor;
        try (ActorScope ignored = new ActorScope(actor)) {
            actor.player.onVictory();
        }
        active.phase = "VICTORY_HOOKS";
    }

    Map<String, Integer> exportPlayerHp() {
        Map<String, Integer> map = new LinkedHashMap<String, Integer>();
        for (Actor actor : actors.values()) {
            map.put(actor.id, Math.max(0, Math.min(actor.player.maxHealth, actor.player.currentHealth)));
        }
        return map;
    }

    Map<String, Integer> exportPlayerMaxHp() {
        Map<String, Integer> map = new LinkedHashMap<String, Integer>();
        for (Actor actor : actors.values()) {
            map.put(actor.id, Math.max(1, actor.player.maxHealth));
        }
        return map;
    }

    Map<String, Integer> exportPlayerGold() {
        Map<String, Integer> map = new LinkedHashMap<String, Integer>();
        for (Actor actor : actors.values()) {
            map.put(actor.id, Math.max(0, actor.player.gold));
        }
        return map;
    }

    Map<String, List<String>> exportPlayerDeckSnapshots() {
        Map<String, List<String>> map = new LinkedHashMap<String, List<String>>();
        for (Actor actor : actors.values()) {
            List<String> list = new ArrayList<String>();
            int extraSeq = 0;
            for (AbstractCard c : actor.player.masterDeck.group) {
                String sid = actor.deckIdentities.get(c.uuid);
                if (sid == null) {
                    sid = actor.id + "/combatdeck/" + combatGeneration + "/" + (extraSeq++);
                }
                list.add(sid + "|" + c.cardID + "|" + c.timesUpgraded + "|" + c.misc);
            }
            map.put(actor.id, list);
        }
        return map;
    }

    Map<String, List<String>> exportPlayerPotions() {
        Map<String, List<String>> map = new LinkedHashMap<String, List<String>>();
        for (Actor actor : actors.values()) {
            List<String> list = new ArrayList<String>();
            for (AbstractPotion p : actor.player.potions) {
                list.add(p instanceof PotionSlot ? "Potion Slot" : p.ID);
            }
            map.put(actor.id, list);
        }
        return map;
    }

    private void reviveBeforeVictory() {
        for (Actor actor : actors.values()) {
            if (!alive(actor)) {
                try (ActorScope ignored = new ActorScope(actor)) {
                    actor.player.isDead = false;
                    actor.player.isDying = false;
                    actor.player.heal(1);
                    revivedPlayers++;
                }
            }
        }
    }

    private static boolean isVanillaCard(AbstractCard card) {
        return card != null && card.getClass().getName().startsWith("com.megacrit.cardcrawl.cards.");
    }

    private static boolean isVanillaPotion(AbstractPotion potion) {
        return potion != null && potion.getClass().getName().startsWith("com.megacrit.cardcrawl.potions.");
    }

    private static boolean isVanillaRelic(AbstractRelic relic) {
        return relic != null && relic.getClass().getName().startsWith("com.megacrit.cardcrawl.relics.");
    }

    /** Verifies every card, relic, and potion ID in VanillaContentCatalog against live STS1 libraries. */
    static String validateVanillaCatalogRuntime() {
        List<String> missing = new ArrayList<String>();
        int cards = 0, relics = 0, potions = 0;
        List<List<String>> cardLists = java.util.Arrays.asList(
                io.spirecoop.core.VanillaContentCatalog.IRONCLAD_CARDS,
                io.spirecoop.core.VanillaContentCatalog.SILENT_CARDS,
                io.spirecoop.core.VanillaContentCatalog.DEFECT_CARDS,
                io.spirecoop.core.VanillaContentCatalog.WATCHER_CARDS,
                io.spirecoop.core.VanillaContentCatalog.COLORLESS_CARDS,
                io.spirecoop.core.VanillaContentCatalog.SPECIAL_EVENT_CARDS,
                io.spirecoop.core.VanillaContentCatalog.CURSE_CARDS,
                java.util.Arrays.asList("AscendersBane", "CurseOfTheBell")
        );
        for (List<String> list : cardLists) {
            for (String id : list) {
                cards++;
                AbstractCard c = CardLibrary.getCard(id);
                if (c == null) {
                    missing.add("CARD:" + id);
                } else {
                    String expectedType = io.spirecoop.core.VanillaContentCatalog.cardType(id);
                    String actualType = c.type.name();
                    if (!expectedType.equals(actualType)) {
                        missing.add("CARDTYPE:" + id + "(expected=" + expectedType + ",actual=" + actualType + ")");
                    }
                }
            }
        }
        List<List<String>> relicLists = java.util.Arrays.asList(
                io.spirecoop.core.VanillaContentCatalog.SHARED_RELICS,
                io.spirecoop.core.VanillaContentCatalog.IRONCLAD_RELICS,
                io.spirecoop.core.VanillaContentCatalog.SILENT_RELICS,
                io.spirecoop.core.VanillaContentCatalog.DEFECT_RELICS,
                io.spirecoop.core.VanillaContentCatalog.WATCHER_RELICS,
                io.spirecoop.core.VanillaContentCatalog.BOSS_RELICS,
                io.spirecoop.core.VanillaContentCatalog.IRONCLAD_BOSS_RELICS,
                io.spirecoop.core.VanillaContentCatalog.SILENT_BOSS_RELICS,
                io.spirecoop.core.VanillaContentCatalog.DEFECT_BOSS_RELICS,
                io.spirecoop.core.VanillaContentCatalog.WATCHER_BOSS_RELICS
        );
        for (List<String> list : relicLists) {
            for (String id : list) {
                relics++;
                if (!com.megacrit.cardcrawl.helpers.RelicLibrary.isARelic(id)) { missing.add("RELIC:" + id); }
            }
        }
        List<List<String>> potionLists = java.util.Arrays.asList(
                io.spirecoop.core.VanillaContentCatalog.SHARED_POTIONS,
                io.spirecoop.core.VanillaContentCatalog.IRONCLAD_POTIONS,
                io.spirecoop.core.VanillaContentCatalog.SILENT_POTIONS,
                io.spirecoop.core.VanillaContentCatalog.DEFECT_POTIONS,
                io.spirecoop.core.VanillaContentCatalog.WATCHER_POTIONS
        );
        for (List<String> list : potionLists) {
            for (String id : list) {
                potions++;
                if (com.megacrit.cardcrawl.helpers.PotionHelper.getPotion(id) == null) { missing.add("POTION:" + id); }
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("VanillaContentCatalog runtime validation failed (" + missing.size() + " missing): " + missing);
        }
        return "cards=" + cards + ",relics=" + relics + ",potions=" + potions;
    }

    /** Instantiates all 54 vanilla Act 1-4 encounters at both A0 and A20 inside real STS1 runtime. */
    static int validateAllEncountersRuntime() {
        String[] encounters = {
                // Act 1 Easy + Hard + Elites + Bosses
                "act1-cultist", "act1-jawworm", "act1-louses2", "act1-small-slimes",
                "act1-slimes", "act1-cultist-slime", "act1-looters", "act1-fungi",
                "act1-slavers", "act1-large-slime", "act1-gremlin-gang", "act1-louses3",
                "act1-exordium-thugs", "act1-exordium-wildlife", "act1-slime-horde",
                "act1-elite-nob", "act1-elite-lagavulin", "act1-elite-sentries",
                "act1-boss-guardian", "act1-boss-hexaghost", "act1-boss-slimeboss", "act1-boss-slime",
                // Act 2 Easy + Hard + Elites + Bosses
                "act2-byrds", "act2-spheric", "act2-chosen-alone", "act2-parasite-alone", "act2-mugger-looter",
                "act2-chosen-mugger", "act2-boss-parasite", "act2-snakeplant", "act2-snecko",
                "act2-centurion-healer", "act2-bandits", "act2-chosen-byrd", "act2-chosen-cultist",
                "act2-parasite-fungi", "act2-sentry-spheric",
                "act2-elite-stabbing", "act2-elite-leader", "act2-elite-slavers",
                "act2-boss-champ", "act2-boss-automaton", "act2-boss-collector",
                // Act 3 Easy + Hard + Elites + Bosses
                "act3-darklings", "act3-orbwalker-single", "act3-3shapes",
                "act3-spiker-repulsor", "act3-boss-orbwalker", "act3-maw", "act3-spiregrowth",
                "act3-writhing", "act3-transient", "act3-4shapes", "act3-2orbwalkers",
                "act3-elite-gianthead", "act3-elite-nemesis", "act3-elite-reptomancer",
                "act3-boss-donudeca", "act3-boss-timeeater", "act3-boss-awakened",
                // Act 4 The Ending
                "act4-shield-spear", "act4-boss-heart"
        };
        int validated = 0;
        List<String> errors = new ArrayList<String>();
        ResumableVanillaCombatAdapter runner = new ResumableVanillaCombatAdapter(true);
        for (int asc : new int[]{0, 20}) {
            for (String enc : encounters) {
                try {
                    runner.smokeCheckOneEncounter(enc, asc);
                    validated++;
                } catch (Throwable err) {
                    errors.add(enc + "@A" + asc + ":" + err.getClass().getSimpleName() + "(" + err.getMessage() + ")");
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("Encounter runtime validation failed (" + errors.size() + "): " + errors);
        }
        return validated;
    }

    private static boolean isCardEffect(AbstractGameEffect effect) {
        return effect instanceof com.megacrit.cardcrawl.vfx.cardManip.ShowCardAndAddToHandEffect
                || effect instanceof com.megacrit.cardcrawl.vfx.cardManip.ShowCardAndAddToDiscardEffect
                || effect instanceof com.megacrit.cardcrawl.vfx.cardManip.ShowCardAndAddToDrawPileEffect;
    }

    private static boolean hasCardEffects(Actor actor) {
        for (AbstractGameEffect effect : actor.effectList) {
            if (isCardEffect(effect)) { return true; }
        }
        for (AbstractGameEffect effect : actor.topLevelEffects) {
            if (isCardEffect(effect)) { return true; }
        }
        return false;
    }

    private static void updateCardEffects(Actor actor) {
        for (AbstractGameEffect effect : new ArrayList<AbstractGameEffect>(actor.effectList)) {
            if (isCardEffect(effect)) {
                effect.update();
                if (effect.isDone) {
                    effect.dispose();
                    actor.effectList.remove(effect);
                }
            }
        }
        for (AbstractGameEffect effect : new ArrayList<AbstractGameEffect>(actor.topLevelEffects)) {
            if (isCardEffect(effect)) {
                effect.update();
                if (effect.isDone) {
                    effect.dispose();
                    actor.topLevelEffects.remove(effect);
                }
            }
        }
    }

    private boolean idle(Actor actor) {
        GameActionManager manager = actor.manager;
        return manager.currentAction == null && manager.actions.isEmpty() && manager.preTurnActions.isEmpty()
                && manager.cardQueue.isEmpty() && manager.monsterQueue.isEmpty() && !manager.usingCard
                && manager.phase == GameActionManager.Phase.WAITING_ON_USER
                && actor.player.cardInUse == null && !actor.screenUp && !SoulGroup.isActive()
                && !hasCardEffects(actor);
    }

    private ActionContext suspendedByOwner(Actor owner) {
        for (ActionContext ctx : suspended.values()) {
            if (ctx.owner == owner) {
                return ctx;
            }
        }
        return null;
    }

    @Override
    public byte[] canonicalBytes() {
        if (active != null) {
            throw new IllegalStateException("Snapshot while an action is actively running");
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeUTF(SCOPE + "/v5");
            out.writeUTF(fixture);
            out.writeLong(combatGeneration);
            out.writeLong(lastCompletedAction);
            out.writeInt(round);
            out.writeUTF(lastEnemyTarget);
            out.writeInt(lastEnemyBlockLoss);
            out.writeBoolean(victory);
            out.writeBoolean(defeat);
            out.writeInt(revivedPlayers);
            out.writeInt(enemyTurnIndex);
            out.writeInt(playerPhaseIndex);
            out.writeUTF(lastOutcome);
            out.writeInt(poisonKills);
            out.writeBoolean(battleStarted);
            out.writeInt(monsterPreparations);
            out.writeInt(spawnedMonsters);
            out.writeBoolean(room.cannotLose);
            if (initialRunRng != null) {
                RunRngSet curRng = exportRunRngSet();
                out.writeInt(curRng.monsterHp().counter());
                out.writeInt(curRng.ai().counter());
                out.writeInt(curRng.shuffle().counter());
                out.writeInt(curRng.cardRandom().counter());
                out.writeInt(curRng.combatMisc().counter());
                out.writeInt(curRng.combatPotion().counter());
            }
            out.writeInt(actors.size());
            for (Actor actor : actors.values()) {
                boolean isSuspended = suspendedByOwner(actor) != null;
                try (ActorScope ignored = new ActorScope(actor)) {
                    if (!isSuspended && !idle(actor)) {
                        throw new IllegalStateException("Non-suspended actor has active work: " + actor.id);
                    }
                    out.writeUTF(actor.id);
                    out.writeUTF(actor.player.chosenClass.name());
                    out.writeBoolean(actor.ended);
                    out.writeBoolean(isSuspended);
                    out.writeInt(actor.generatedCards);
                    out.writeInt(actor.player.currentHealth);
                    out.writeBoolean(actor.player.isDead);
                    out.writeBoolean(actor.player.isDying);
                    out.writeBoolean(actor.player.isBloodied);
                    out.writeInt(actor.player.lastDamageTaken);
                    out.writeInt(actor.player.damagedThisCombat);
                    out.writeInt(actor.player.maxHealth);
                    out.writeInt(actor.player.currentBlock);
                    out.writeInt(EnergyPanel.totalCount);
                    out.writeInt(actor.player.cardsPlayedThisTurn);
                    out.writeInt(actor.player.gameHandSize);
                    out.writeInt(actor.player.energy.energyMaster);
                    out.writeUTF(actor.player.stance == null ? "NONE" : actor.player.stance.ID);
                    out.writeInt(actor.player.masterMaxOrbs);
                    out.writeInt(actor.player.maxOrbs);
                    out.writeInt(actor.player.orbs.size());
                    for (AbstractOrb orb : actor.player.orbs) {
                        out.writeUTF(orb.ID == null ? "Empty" : orb.ID);
                        out.writeInt(orb.passiveAmount);
                        out.writeInt(orb.evokeAmount);
                        out.writeInt(field(AbstractOrb.class, "basePassiveAmount").getInt(orb));
                        out.writeInt(field(AbstractOrb.class, "baseEvokeAmount").getInt(orb));
                    }
                    out.writeInt(actor.manager.orbsChanneledThisCombat.size());
                    for (AbstractOrb orb : actor.manager.orbsChanneledThisCombat) {
                        out.writeUTF(orb.ID == null ? "Empty" : orb.ID);
                    }
                    TreeMap<String, Integer> sortedStances = new TreeMap<String, Integer>(actor.manager.uniqueStancesThisCombat);
                    out.writeInt(sortedStances.size());
                    for (Map.Entry<String, Integer> se : sortedStances.entrySet()) {
                        out.writeUTF(se.getKey());
                        out.writeInt(se.getValue());
                    }
                    out.writeInt(actor.manager.mantraGained);
                    // Potions
                    out.writeInt(actor.player.potions.size());
                    for (AbstractPotion potion : actor.player.potions) {
                        out.writeUTF(potion.ID == null ? "Potion Slot" : potion.ID);
                        out.writeInt(potion.slot);
                        out.writeInt(potion.getPotency());
                        out.writeBoolean(potion.targetRequired);
                    }
                    // Relics
                    out.writeInt(actor.player.relics.size());
                    for (AbstractRelic relic : actor.player.relics) {
                        if (!isVanillaRelic(relic)) {
                            throw new IllegalStateException("Unsupported non-vanilla relic: " + relic.relicId);
                        }
                        out.writeUTF(relic.relicId);
                        out.writeInt(relic.counter);
                        out.writeBoolean(relic.usedUp);
                        out.writeBoolean(relic.grayscale);
                    }
                    writePile(out, actor.player.masterDeck);
                    writePowers(out, actor.player.powers);
                    writePile(out, actor.player.hand);
                    writePile(out, actor.player.drawPile);
                    writePile(out, actor.player.discardPile);
                    writePile(out, actor.player.exhaustPile);
                    writePile(out, actor.player.limbo);
                    out.writeInt(actor.drawHistory.size());
                    for (AbstractCard card : actor.drawHistory) {
                        out.writeUTF(identity(card));
                    }
                    out.writeInt(actor.discardedNumber);
                    out.writeInt(actor.statistics.size());
                    for (Field f : actor.statistics.keySet()) {
                        out.writeUTF(f.getName());
                        out.writeInt(f.getInt(null));
                    }
                    out.writeInt(actor.manager.cardsPlayedThisCombat.size());
                    for (AbstractCard card : actor.manager.cardsPlayedThisCombat) {
                        out.writeUTF(identity(card));
                    }
                }
            }
            out.writeInt(suspended.size());
            for (ActionContext ctx : suspended.values()) {
                Actor owner = ctx.owner;
                out.writeLong(ctx.actionId);
                out.writeUTF(owner.id);
                out.writeUTF(ctx.phase);
                out.writeLong(ctx.choiceId);
                out.writeUTF(ctx.choiceOwner);
                out.writeBoolean(ctx.choiceConsumed);
                out.writeUTF(ctx.lastOutcome);
                try (ActorScope ignored = new ActorScope(owner)) {
                    out.writeBoolean(owner.screenUp);
                    out.writeUTF(owner.screen.name());
                    if (owner.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
                        out.writeInt(owner.selection.numCardsToSelect);
                        out.writeBoolean(owner.selection.upTo);
                        out.writeBoolean(owner.selection.canPickZero);
                        out.writeBoolean(handAnyNumber(owner.selection));
                        out.writeInt(owner.selection.numSelected);
                        out.writeBoolean(owner.selection.wereCardsRetrieved);
                        writePile(out, owner.selection.selectedCards);
                    } else if (owner.screen == AbstractDungeon.CurrentScreen.GRID) {
                        out.writeInt(gridNumCards(owner.gridSelect));
                        out.writeBoolean(owner.gridSelect.anyNumber);
                        out.writeInt(owner.gridSelect.targetGroup == null ? 0 : owner.gridSelect.targetGroup.size());
                        if (owner.gridSelect.targetGroup != null) {
                            writePile(out, owner.gridSelect.targetGroup);
                        }
                        out.writeInt(owner.gridSelect.selectedCards.size());
                        for (AbstractCard sc : owner.gridSelect.selectedCards) {
                            out.writeUTF(identity(sc));
                        }
                    } else if (owner.screen == AbstractDungeon.CurrentScreen.CARD_REWARD) {
                        out.writeBoolean(cardRewardBool(owner.cardReward, "chooseOne"));
                        out.writeBoolean(cardRewardBool(owner.cardReward, "discovery"));
                        out.writeBoolean(cardRewardBool(owner.cardReward, "codex"));
                        out.writeBoolean(cardRewardBool(owner.cardReward, "skippable"));
                        out.writeInt(owner.cardReward.rewardGroup == null ? 0 : owner.cardReward.rewardGroup.size());
                        if (owner.cardReward.rewardGroup != null) {
                            for (AbstractCard rc : owner.cardReward.rewardGroup) {
                                out.writeUTF(rc.cardID);
                                out.writeInt(rc.timesUpgraded);
                            }
                        }
                    }
                    out.writeUTF(owner.manager.phase.name());
                    out.writeBoolean(owner.manager.usingCard);
                    out.writeUTF(owner.manager.currentAction == null ? "" : owner.manager.currentAction.getClass().getName());
                    out.writeBoolean(owner.manager.currentAction != null && owner.manager.currentAction.isDone);
                    out.writeInt(owner.manager.actions.size());
                    for (AbstractGameAction queued : owner.manager.actions) {
                        out.writeUTF(queued.getClass().getName());
                    }
                    out.writeInt(owner.manager.cardQueue.size());
                    out.writeInt(owner.manager.preTurnActions.size());
                    out.writeInt(owner.manager.monsterQueue.size());
                    out.writeUTF(owner.player.cardInUse == null ? "" : identity(owner.player.cardInUse));
                }
            }
            out.writeInt(enemies.size());
            for (Map.Entry<String, AbstractMonster> entry : enemies.entrySet()) {
                AbstractMonster monster = entry.getValue();
                out.writeUTF(entry.getKey());
                out.writeUTF(enemyTargets.get(entry.getKey()) == null ? "" : enemyTargets.get(entry.getKey()));
                out.writeUTF(monster.id);
                out.writeInt(monster.currentHealth);
                out.writeInt(monster.maxHealth);
                out.writeInt(monster.currentBlock);
                out.writeBoolean(monster.isDying);
                out.writeBoolean(monster.isDead);
                out.writeBoolean(monster.halfDead);
                out.writeByte(monster.nextMove);
                out.writeUTF(monster.intent.name());
                out.writeInt(monster.moveHistory.size());
                for (Byte move : monster.moveHistory) {
                    out.writeByte(move);
                }
                out.writeInt(monster.damage.size());
                for (com.megacrit.cardcrawl.cards.DamageInfo damage : monster.damage) {
                    out.writeInt(damage.base);
                    out.writeInt(damage.output);
                }
                writePowers(out, monster.powers);
            }
            int rngCount = 0;
            for (Object value : globals.values()) {
                if (value instanceof Random) {
                    rngCount++;
                }
            }
            out.writeInt(rngCount);
            for (Map.Entry<Field, Object> entry : globals.entrySet()) {
                if (entry.getValue() instanceof Random) {
                    Random rng = (Random) entry.getValue();
                    out.writeUTF(entry.getKey().getName());
                    out.writeInt(rng.counter);
                    out.writeLong(rng.random.getState(0));
                    out.writeLong(rng.random.getState(1));
                }
            }
            out.flush();
            return buffer.toByteArray();
        } catch (IOException | IllegalAccessException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void writePile(DataOutputStream out, CardGroup pile) throws IOException {
        out.writeInt(pile.size());
        for (AbstractCard card : pile.group) {
            out.writeUTF(identity(card));
            out.writeUTF(card.cardID);
            out.writeInt(card.timesUpgraded);
            out.writeInt(card.cost);
            out.writeInt(card.costForTurn);
            out.writeInt(card.baseDamage);
            out.writeInt(card.baseBlock);
            out.writeInt(card.baseMagicNumber);
            out.writeInt(card.magicNumber);
            out.writeBoolean(card.exhaust);
            out.writeBoolean(card.freeToPlayOnce);
            out.writeBoolean(card.isEthereal);
            out.writeBoolean(card.retain);
            out.writeBoolean(card.selfRetain);
        }
    }

    private void writePowers(DataOutputStream out, List<AbstractPower> powers) throws IOException {
        out.writeInt(powers.size());
        for (AbstractPower power : powers) {
            if (!power.getClass().getName().startsWith("com.megacrit.cardcrawl.powers.")) {
                throw new IllegalStateException("Unsupported non-vanilla power: " + power.ID);
            }
            out.writeUTF(power.ID);
            out.writeInt(power.amount);
            out.writeUTF(creatureId(power.owner));
            if (power.getClass() == com.megacrit.cardcrawl.powers.VulnerablePower.class
                    || power.getClass() == com.megacrit.cardcrawl.powers.WeakPower.class
                    || power.getClass() == com.megacrit.cardcrawl.powers.FrailPower.class) {
                try {
                    out.writeBoolean(field(power.getClass(), "justApplied").getBoolean(power));
                } catch (IllegalAccessException error) {
                    throw new IllegalStateException(error);
                }
            } else if (power.getClass() == com.megacrit.cardcrawl.powers.PoisonPower.class) {
                try {
                    out.writeUTF(creatureId((com.megacrit.cardcrawl.core.AbstractCreature) field(power.getClass(), "source").get(power)));
                } catch (IllegalAccessException error) {
                    throw new IllegalStateException(error);
                }
            }
        }
    }

    private String creatureId(com.megacrit.cardcrawl.core.AbstractCreature creature) {
        for (Map.Entry<String, AbstractMonster> entry : enemies.entrySet()) {
            if (creature == entry.getValue()) {
                return entry.getKey();
            }
        }
        for (Actor actor : actors.values()) {
            if (creature == actor.player) {
                return actor.id;
            }
        }
        throw new IllegalStateException("Unregistered power owner/source");
    }

    private void registerGeneratedCards(long actionId) {
        for (Actor actor : actors.values()) {
            for (CardGroup pile : new CardGroup[]{actor.player.hand, actor.player.drawPile, actor.player.discardPile,
                    actor.player.exhaustPile, actor.player.limbo}) {
                for (AbstractCard card : pile.group) {
                    if (identities.containsKey(card)) {
                        continue;
                    }
                    if (!isVanillaCard(card) || actor.generatedCards >= 1000) {
                        throw new IllegalStateException("Unsupported generated card: " + card.cardID);
                    }
                    identities.put(card, actor.id + "/generated/" + actionId + "/" + (++actor.generatedCards));
                }
            }
        }
    }

    private String identity(AbstractCard card) {
        String id = identities.get(card);
        if (id == null) {
            throw new IllegalStateException("Unregistered card: " + card.cardID);
        }
        return id;
    }

    private AbstractCard find(CardGroup pile, String id) {
        for (AbstractCard card : pile.group) {
            if (identity(card).equals(id)) {
                return card;
            }
        }
        return null;
    }

    private static String decodeChoiceString(byte[] payload) {
        if (payload.length > 512) {
            throw new IllegalArgumentException("Choice payload too long");
        }
        String id = new String(payload, StandardCharsets.UTF_8);
        if (!java.util.Arrays.equals(payload, id.getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("Invalid UTF-8 choice payload");
        }
        return id;
    }

    private Actor actorAt(int index) {
        return new ArrayList<Actor>(actors.values()).get(index);
    }

    private AbstractMonster monsterAt(int index) {
        return new ArrayList<AbstractMonster>(enemies.values()).get(index);
    }

    private boolean alive(Actor actor) {
        return actor.player.currentHealth > 0 && !actor.player.isDead && !actor.player.isDying;
    }

    private static boolean monsterAlive(AbstractMonster monster) {
        return monster != null && monster.currentHealth > 0 && !monster.isDying && !monster.isDead && !monster.halfDead;
    }

    private static boolean monsterActiveInTurn(AbstractMonster monster) {
        return monster != null && !monster.isDying && !monster.isDead && (monster.currentHealth > 0 || monster.halfDead);
    }

    private boolean anyPlayerAlive() {
        for (Actor actor : actors.values()) {
            if (alive(actor)) {
                return true;
            }
        }
        return false;
    }

    private Actor firstLivingPlayer() {
        for (Actor actor : actors.values()) {
            if (alive(actor)) {
                return actor;
            }
        }
        throw new IllegalStateException("No surviving player");
    }

    private boolean livingPlayersEnded() {
        for (Actor actor : actors.values()) {
            if (alive(actor) && !actor.ended) {
                return false;
            }
        }
        return true;
    }

    private boolean allEnemiesDefeated() {
        if (room.cannotLose) { return false; }
        for (AbstractMonster monster : enemies.values()) {
            if (monsterAlive(monster) || monster.halfDead) {
                return false;
            }
        }
        return true;
    }

    // Native rendering split into 2 passes matching STS1's exact draw order:
    //   1) renderBattleWorld() inside AbstractRoom.render (behind scene foreground)
    //   2) renderBattleHand() inside OverlayMenu.render postfix (in front of scene foreground!)
    void renderBattle(SpriteBatch batch, String localOwner) {
        renderBattleWorld(batch, localOwner, null, null);
        renderBattleHand(batch, localOwner, null, null, -1f, -1f, false, null);
    }

    void renderBattleWorld(SpriteBatch batch, String localOwner, String selectedEnemyId, String hoveredEnemyId) {
        float width = Settings.WIDTH;
        float height = Settings.HEIGHT;
        int pIdx = 0;
        float pStart = actors.size() > 2 ? 0.12f : 0.16f;
        float pStep = actors.size() > 2 ? 0.11f : 0.135f;
        for (Actor actor : actors.values()) {
            try (ActorScope ignored = new ActorScope(actor)) {
                actor.player.drawX = width * (pStart + pIdx * pStep);
                actor.player.drawY = height * 0.44f;
                actor.player.hb.move(actor.player.drawX, actor.player.drawY + actor.player.hb.height / 2);
                actor.player.healthHb.move(actor.player.drawX, actor.player.drawY - 20);
                actor.player.hb.update();
                actor.player.healthHb.update();
                actor.player.updateAnimations();
                invokeUpdateHealthBar(actor.player);
                actor.player.updatePowers();
                actor.player.render(batch);
                String tag = actor.id + (actor.id.equals(localOwner) ? " (You)" : "")
                        + (actor.ended ? " [END]" : "");
                FontHelper.renderFontCentered(batch, FontHelper.tipBodyFont, tag,
                        actor.player.drawX, actor.player.drawY + actor.player.hb.height + 22f * Settings.scale,
                        actor.id.equals(localOwner) ? Color.LIME : Color.GOLD);
                updateAndRenderNonCardEffects(actor, batch);
            }
            pIdx++;
        }
        Actor local = actors.get(localOwner);
        try (ActorScope ignored = new ActorScope(local)) {
            int eIdx = 0;
            float eStart = actors.size() > 2 ? 0.64f : 0.62f;
            float eStep = actors.size() > 2 ? 0.155f : 0.165f;
            for (Map.Entry<String, AbstractMonster> entry : enemies.entrySet()) {
                String enemyId = entry.getKey();
                AbstractMonster monster = entry.getValue();
                if (monsterAlive(monster)) {
                    monster.drawX = width * (eStart + eIdx * eStep);
                    monster.drawY = height * 0.44f;
                    monster.hb.move(monster.drawX, monster.drawY + monster.hb.height / 2);
                    monster.healthHb.move(monster.drawX, monster.drawY - 20);
                    monster.intentHb.move(monster.hb.cX, monster.hb.cY + monster.hb.height / 2.0f + 48.0f * Settings.scale);
                    monster.hb.update();
                    monster.healthHb.update();
                    monster.intentHb.update();
                    monster.updateAnimations();
                    invokeUpdateHealthBar(monster);
                    monster.updatePowers();
                    // Fade intent icon & attack damage number into full visibility!
                    monster.intentAlpha = MathHelper.fadeLerpSnap(monster.intentAlpha, monster.intentAlphaTarget);
                    monster.render(batch);
                    if (enemyId.equals(hoveredEnemyId) || enemyId.equals(selectedEnemyId)) {
                        monster.renderReticle(batch);
                    }
                    String targetPlayer = enemyTargets.get(enemyId);
                    if (targetPlayer != null && !"ALL".equals(targetPlayer)) {
                        Color badgeColor = targetPlayer.equals(localOwner)
                                ? new Color(1.0f, 0.42f, 0.42f, 1.0f) : Color.GOLD;
                        FontHelper.renderFontCentered(batch, FontHelper.tipBodyFont, "-> " + targetPlayer,
                                monster.hb.cX, monster.hb.cY + monster.hb.height / 2.0f + 86.0f * Settings.scale,
                                badgeColor);
                    }
                }
                eIdx++;
            }
        }
    }

    void renderBattleHand(SpriteBatch batch, String localOwner, String selectedEnemyId,
                          String draggedCardId, float dragX, float dragY,
                          boolean targetingEnemy, String hoveredEnemyId) {
        float width = Settings.WIDTH;
        float height = Settings.HEIGHT;
        Actor local = actors.get(localOwner);
        if (local == null) { return; }
        try (ActorScope ignored = new ActorScope(local)) {
            int count = local.player.hand.size();
            float spacing = handSpacing(count);
            float mx = com.megacrit.cardcrawl.helpers.input.InputHelper.mX;
            float my = com.megacrit.cardcrawl.helpers.input.InputHelper.mY;
            int hoveredIdx = (draggedCardId != null) ? -1 : hitTestHandIndex(local, mx, my);
            int draggedIdx = -1;
            if (draggedCardId != null) {
                for (int i = 0; i < count; i++) {
                    if (draggedCardId.equals(identity(local.player.hand.group.get(i)))) {
                        draggedIdx = i;
                        break;
                    }
                }
            }
            AbstractMonster previewTarget = selectedEnemyId == null ? null : enemies.get(selectedEnemyId);
            if (!monsterAlive(previewTarget)) {
                previewTarget = enemies.get(firstLivingEnemyId());
            }
            local.player.hand.applyPowers();
            for (int index = 0; index < count; index++) {
                if (index == hoveredIdx || index == draggedIdx) { continue; }
                AbstractCard card = local.player.hand.group.get(index);
                card.calculateCardDamage(previewTarget);
                card.lighten(true);
                boolean playable = !local.ended && !finished() && alive(local)
                        && card.canUse(local.player, card.target == AbstractCard.CardTarget.ENEMY ? previewTarget : null);
                if (playable) { card.beginGlowing(); } else { card.stopGlowing(); }
                card.update();
                card.current_x = card.target_x = handCardCenterX(index, count, spacing, width);
                card.current_y = card.target_y = height * 0.14f;
                card.drawScale = card.targetDrawScale = count > 7 ? 0.50f : 0.62f;
                card.angle = card.targetAngle = 0;
                card.render(batch);
            }
            if (hoveredIdx >= 0 && hoveredIdx < count) {
                AbstractCard card = local.player.hand.group.get(hoveredIdx);
                card.calculateCardDamage(previewTarget);
                card.lighten(true);
                boolean playable = !local.ended && !finished() && alive(local)
                        && card.canUse(local.player, card.target == AbstractCard.CardTarget.ENEMY ? previewTarget : null);
                if (playable) { card.beginGlowing(); } else { card.stopGlowing(); }
                card.update();
                card.current_x = card.target_x = handCardCenterX(hoveredIdx, count, spacing, width);
                card.current_y = card.target_y = height * 0.25f;
                card.drawScale = card.targetDrawScale = 0.84f;
                card.angle = card.targetAngle = 0;
                card.render(batch);
            }
            if (draggedIdx >= 0 && draggedIdx < count) {
                AbstractCard card = local.player.hand.group.get(draggedIdx);
                AbstractMonster hoveredMon = hoveredEnemyId == null ? previewTarget : enemies.get(hoveredEnemyId);
                card.calculateCardDamage(hoveredMon);
                card.lighten(true);
                card.beginGlowing();
                card.update();
                if (targetingEnemy) {
                    card.current_x = card.target_x = width * 0.50f;
                    card.current_y = card.target_y = height * 0.24f;
                    card.drawScale = card.targetDrawScale = 0.84f;
                } else {
                    card.current_x = card.target_x = dragX;
                    card.current_y = card.target_y = dragY;
                    card.drawScale = card.targetDrawScale = 0.84f;
                }
                card.angle = card.targetAngle = 0;
                card.render(batch);
            }
        }
    }

    private static void updateAndRenderNonCardEffects(Actor actor, SpriteBatch batch) {
        for (int i = actor.effectList.size() - 1; i >= 0; i--) {
            AbstractGameEffect e = actor.effectList.get(i);
            if (isCardEffect(e)) { continue; }
            e.update();
            if (e.isDone) {
                e.dispose();
                actor.effectList.remove(i);
            } else {
                e.render(batch);
            }
        }
        for (int i = actor.topLevelEffects.size() - 1; i >= 0; i--) {
            AbstractGameEffect e = actor.topLevelEffects.get(i);
            if (isCardEffect(e)) { continue; }
            e.update();
            if (e.isDone) {
                e.dispose();
                actor.topLevelEffects.remove(i);
            } else {
                e.render(batch);
            }
        }
    }

    private static float handSpacing(int count) {
        if (count <= 5) { return 0.115f; }
        if (count <= 7) { return 0.095f; }
        return 0.075f;
    }

    private static float handCardCenterX(int index, int count, float spacing, float width) {
        return width * (0.5f + (index - (count - 1) / 2.0f) * spacing);
    }

    private static int hitTestHandIndex(Actor local, float screenX, float screenY) {
        if (local == null || screenX < 0 || screenY < 0) { return -1; }
        float width = Settings.WIDTH;
        float height = Settings.HEIGHT;
        float ny = screenY / height;
        if (ny < 0.02f || ny > 0.34f) { return -1; }
        int count = local.player.hand.size();
        float spacing = handSpacing(count);
        float halfW = Math.max(width * spacing * 0.48f, 62f * Settings.scale);
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            float cx = handCardCenterX(i, count, spacing, width);
            float dist = Math.abs(screenX - cx);
            if (dist <= halfW && dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        return best;
    }

    String hitTestHandCard(String ownerId, float screenX, float screenY) {
        Actor local = actors.get(ownerId);
        int idx = hitTestHandIndex(local, screenX, screenY);
        if (idx < 0 || idx >= local.player.hand.size()) { return null; }
        return identity(local.player.hand.group.get(idx));
    }

    String hitTestEnemy(float screenX, float screenY) {
        float width = Settings.WIDTH;
        float height = Settings.HEIGHT;
        int eIdx = 0;
        float eStart = actors.size() > 2 ? 0.64f : 0.62f;
        float eStep = actors.size() > 2 ? 0.155f : 0.165f;
        for (Map.Entry<String, AbstractMonster> entry : enemies.entrySet()) {
            AbstractMonster m = entry.getValue();
            if (monsterAlive(m)) {
                float cx = width * (eStart + eIdx * eStep);
                float cy = height * 0.44f + Math.max(80f * Settings.scale, m.hb.height / 2.0f);
                float hw = Math.max(95f * Settings.scale, m.hb.width * 0.60f);
                float hh = Math.max(110f * Settings.scale, m.hb.height * 0.60f);
                if (Math.abs(screenX - cx) <= hw && Math.abs(screenY - cy) <= hh) {
                    return entry.getKey();
                }
            }
            eIdx++;
        }
        return null;
    }

    float[] enemyCenter(String enemyId) {
        AbstractMonster m = enemies.get(enemyId);
        if (m == null) { return null; }
        return new float[]{m.hb.cX, m.hb.cY};
    }

    /** Renders mouse-clickable native cards when the local player is suspended on HAND_SELECT/GRID/CARD_REWARD. */
    void renderChoiceOverlay(SpriteBatch batch, String ownerId) {
        Actor local = actors.get(ownerId);
        if (local == null || !local.screenUp || suspendedByOwner(local) == null) { return; }
        List<AbstractCard> cards = choiceCards(local);
        if (cards.isEmpty()) { return; }
        float width = Settings.WIDTH;
        float height = Settings.HEIGHT;
        int count = cards.size();
        float spacing = count > 5 ? 0.12f : 0.16f;
        try (ActorScope ignored = new ActorScope(local)) {
            for (int i = 0; i < count; i++) {
                AbstractCard c = cards.get(i);
                c.update();
                c.current_x = c.target_x = width * (0.5f + (i - (count - 1) / 2.0f) * spacing);
                c.current_y = c.target_y = height * 0.56f;
                c.drawScale = c.targetDrawScale = 0.78f;
                c.angle = c.targetAngle = 0;
                c.render(batch);
            }
        }
    }

    String hitTestChoiceOption(String ownerId, float screenX, float screenY) {
        Actor local = actors.get(ownerId);
        if (local == null || !local.screenUp || suspendedByOwner(local) == null) { return null; }
        List<String> ids = choiceOptionIds(ownerId);
        if (ids.isEmpty()) { return null; }
        float width = Settings.WIDTH;
        float height = Settings.HEIGHT;
        if (Math.abs(screenY - height * 0.56f) > 175f * Settings.scale) { return null; }
        int count = ids.size();
        float spacing = count > 5 ? 0.12f : 0.16f;
        for (int i = 0; i < count; i++) {
            float cx = width * (0.5f + (i - (count - 1) / 2.0f) * spacing);
            if (Math.abs(screenX - cx) <= 105f * Settings.scale) {
                return ids.get(i);
            }
        }
        return null;
    }

    private List<AbstractCard> choiceCards(Actor a) {
        List<AbstractCard> out = new ArrayList<AbstractCard>();
        if (a.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
            out.addAll(a.player.hand.group);
        } else if (a.screen == AbstractDungeon.CurrentScreen.GRID && a.gridSelect.targetGroup != null) {
            out.addAll(a.gridSelect.targetGroup.group);
        } else if (a.screen == AbstractDungeon.CurrentScreen.CARD_REWARD && a.cardReward.rewardGroup != null) {
            out.addAll(a.cardReward.rewardGroup);
        }
        return out;
    }

    /**
     * Mirrors local actor's live energy, HP, block, and combat piles onto STS1's native
     * AbstractDungeon.player &amp; EnergyPanel so the native Energy Orb, Draw/Discard/Exhaust panels,
     * and TopPanel HP bar display real-time live values throughout combat.
     */
    void syncLocalDungeonVisuals(String ownerId) {
        Actor local = actors.get(ownerId);
        if (local == null || AbstractDungeon.player == null) { return; }
        EnergyPanel.totalCount = local.energy;
        if (AbstractDungeon.player.energy != null) {
            AbstractDungeon.player.energy.energyMaster = local.player.energy.energyMaster;
            AbstractDungeon.player.energy.energy = local.energy;
        }
        AbstractDungeon.player.maxHealth = local.player.maxHealth;
        AbstractDungeon.player.currentHealth = Math.max(0, Math.min(local.player.maxHealth, local.player.currentHealth));
        AbstractDungeon.player.currentBlock = local.player.currentBlock;
        AbstractDungeon.player.gold = local.player.gold;
        AbstractDungeon.player.drawPile.group.clear();
        AbstractDungeon.player.drawPile.group.addAll(local.player.drawPile.group);
        AbstractDungeon.player.discardPile.group.clear();
        AbstractDungeon.player.discardPile.group.addAll(local.player.discardPile.group);
        AbstractDungeon.player.exhaustPile.group.clear();
        AbstractDungeon.player.exhaustPile.group.addAll(local.player.exhaustPile.group);
    }

    // Diagnostic, assertion, and interactive UI accessors
    boolean started() { return battleStarted; }
    int suspendedCount() { return suspended.size(); }
    boolean isSuspended(long actionId) { return suspended.containsKey(actionId); }
    boolean isOwnerSuspended(String ownerId) { return suspendedByOwner(actors.get(ownerId)) != null; }
    long suspendedActionId(String ownerId) {
        ActionContext ctx = suspendedByOwner(actors.get(ownerId));
        return ctx == null ? 0L : ctx.actionId;
    }
    long suspendedChoiceId(String ownerId) {
        ActionContext ctx = suspendedByOwner(actors.get(ownerId));
        return ctx == null ? 0L : ctx.choiceId;
    }
    String suspendedScreenKind(String ownerId) {
        Actor a = actors.get(ownerId);
        return (a == null || !a.screenUp || suspendedByOwner(a) == null) ? "NONE" : a.screen.name();
    }
    List<String> choiceOptionIds(String ownerId) {
        Actor a = actors.get(ownerId);
        List<String> out = new ArrayList<String>();
        if (a == null || !a.screenUp) { return out; }
        if (a.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
            for (AbstractCard c : a.player.hand.group) { out.add(identity(c)); }
        } else if (a.screen == AbstractDungeon.CurrentScreen.GRID && a.gridSelect.targetGroup != null) {
            for (AbstractCard c : a.gridSelect.targetGroup.group) { out.add(identity(c)); }
        } else if (a.screen == AbstractDungeon.CurrentScreen.CARD_REWARD && a.cardReward.rewardGroup != null) {
            for (int i = 0; i < a.cardReward.rewardGroup.size(); i++) { out.add(Integer.toString(i)); }
        }
        return out;
    }
    List<String> choiceOptionLabels(String ownerId) {
        Actor a = actors.get(ownerId);
        List<String> out = new ArrayList<String>();
        if (a == null || !a.screenUp) { return out; }
        if (a.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
            for (AbstractCard c : a.player.hand.group) { out.add(c.name); }
        } else if (a.screen == AbstractDungeon.CurrentScreen.GRID && a.gridSelect.targetGroup != null) {
            for (AbstractCard c : a.gridSelect.targetGroup.group) { out.add(c.name); }
        } else if (a.screen == AbstractDungeon.CurrentScreen.CARD_REWARD && a.cardReward.rewardGroup != null) {
            for (AbstractCard c : a.cardReward.rewardGroup) { out.add(c.name); }
        }
        return out;
    }
    boolean choiceCanPickZero(String ownerId) {
        Actor a = actors.get(ownerId);
        if (a == null || !a.screenUp) { return false; }
        if (a.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
            return a.selection.canPickZero || handAnyNumber(a.selection);
        }
        if (a.screen == AbstractDungeon.CurrentScreen.GRID) {
            return a.gridSelect.anyNumber;
        }
        if (a.screen == AbstractDungeon.CurrentScreen.CARD_REWARD) {
            return cardRewardBool(a.cardReward, "skippable");
        }
        return false;
    }
    int choiceRequiredMin(String ownerId) {
        Actor a = actors.get(ownerId);
        if (a == null || !a.screenUp) { return 0; }
        if (a.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
            if (a.selection.canPickZero || handAnyNumber(a.selection)) { return 0; }
            if (a.selection.upTo) { return Math.min(1, a.player.hand.size()); }
            return Math.min(a.selection.numCardsToSelect, a.player.hand.size());
        }
        if (a.screen == AbstractDungeon.CurrentScreen.GRID && a.gridSelect.targetGroup != null) {
            if (a.gridSelect.anyNumber) { return 0; }
            int num = gridNumCards(a.gridSelect);
            return num < 0 ? a.gridSelect.targetGroup.size() : Math.min(num, a.gridSelect.targetGroup.size());
        }
        if (a.screen == AbstractDungeon.CurrentScreen.CARD_REWARD) {
            return cardRewardBool(a.cardReward, "skippable") ? 0 : 1;
        }
        return 0;
    }
    int choiceMaxCount(String ownerId) {
        Actor a = actors.get(ownerId);
        if (a == null || !a.screenUp) { return 0; }
        if (a.screen == AbstractDungeon.CurrentScreen.HAND_SELECT) {
            int req = a.selection.numCardsToSelect;
            return (handAnyNumber(a.selection) && req <= 0) ? a.player.hand.size() : Math.min(Math.max(1, req), a.player.hand.size());
        }
        if (a.screen == AbstractDungeon.CurrentScreen.GRID && a.gridSelect.targetGroup != null) {
            int num = gridNumCards(a.gridSelect);
            return num < 0 ? a.gridSelect.targetGroup.size() : Math.min(num, a.gridSelect.targetGroup.size());
        }
        return 1;
    }
    byte[] autoChoicePayload(String ownerId) {
        List<String> opts = choiceOptionIds(ownerId);
        int min = choiceRequiredMin(ownerId);
        if (min == 0) {
            // For optional GRID (e.g., Scry), discard 1st card if present to exercise real state mutation, else NONE
            Actor a = actors.get(ownerId);
            if (a != null && a.screen == AbstractDungeon.CurrentScreen.GRID && !opts.isEmpty()) {
                return cardPayload(opts.get(0));
            }
            return cardPayload("NONE");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < min && i < opts.size(); i++) {
            if (i > 0) { sb.append(','); }
            sb.append(opts.get(i));
        }
        return cardPayload(sb.toString());
    }
    int enemyHealth() { return enemy.currentHealth; }
    int enemyHealth(String id) { return enemies.get(id).currentHealth; }
    int enemyMaxHealth(String id) { return enemies.get(id).maxHealth; }
    int enemyBlock(String id) { return enemies.get(id).currentBlock; }
    boolean enemyAlive(String id) { return monsterAlive(enemies.get(id)); }
    boolean enemyHalfDead(String id) { AbstractMonster m = enemies.get(id); return m != null && m.halfDead; }
    int spawnedMonsterCount() { return spawnedMonsters; }
    int livingEnemyCount() {
        int c = 0;
        for (AbstractMonster m : enemies.values()) { if (monsterAlive(m)) { c++; } }
        return c;
    }
    String enemyIntentTarget(String id) { return enemyTargets.get(id); }
    int enemyIntentDamage(String id) { return enemies.get(id).getIntentDmg(); }
    String enemyIntentLabel(String id) {
        AbstractMonster m = enemies.get(id);
        int dmg = m.getIntentDmg();
        return dmg >= 0 ? ("ATK " + dmg) : m.intent.name();
    }
    List<String> enemyIds() { return new ArrayList<String>(enemies.keySet()); }
    String firstLivingEnemyId() {
        for (Map.Entry<String, AbstractMonster> e : enemies.entrySet()) {
            if (monsterAlive(e.getValue())) { return e.getKey(); }
        }
        return "enemy/0";
    }
    int vulnerable() { return enemy.hasPower("Vulnerable") ? enemy.getPower("Vulnerable").amount : 0; }
    int vulnerable(String enemyId) { AbstractMonster m = enemies.get(enemyId); return m.hasPower("Vulnerable") ? m.getPower("Vulnerable").amount : 0; }
    int enemyPowerAmount(String enemyId, String powerId) { AbstractMonster m = enemies.get(enemyId); AbstractPower p = m.getPower(powerId); return p == null ? 0 : p.amount; }
    int powerAmount(String ownerId, String powerId) { AbstractPower p = actors.get(ownerId).player.getPower(powerId); return p == null ? 0 : p.amount; }
    String playerPowersSummary(String ownerId) { return formatPowers(actors.get(ownerId).player.powers); }
    String enemyPowersSummary(String enemyId) { AbstractMonster m = enemies.get(enemyId); return m == null ? "" : formatPowers(m.powers); }
    String orbsSummary(String ownerId) {
        List<AbstractOrb> orbs = actors.get(ownerId).player.orbs;
        if (orbs == null || orbs.isEmpty()) { return ""; }
        StringBuilder sb = new StringBuilder();
        for (AbstractOrb o : orbs) {
            if (o.ID != null && !"Empty".equals(o.ID)) {
                if (sb.length() > 0) { sb.append(','); }
                sb.append(o.ID.substring(0, Math.min(3, o.ID.length())));
            }
        }
        return sb.length() == 0 ? "" : (" Orbs:[" + sb + "]");
    }
    String potionId(String id, int slot) {
        AbstractPotion p = actors.get(id).player.potions.get(slot);
        return (p == null || p instanceof PotionSlot) ? "" : p.ID;
    }
    private static String formatPowers(List<AbstractPower> powers) {
        if (powers == null || powers.isEmpty()) { return ""; }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (AbstractPower p : powers) {
            if (shown >= 4) { sb.append("+"); break; }
            if (sb.length() > 0) { sb.append(' '); }
            String nm = p.name != null && !p.name.isEmpty() ? p.name : p.ID;
            sb.append(nm);
            if (p.amount != 0 && p.amount != -1) { sb.append(':').append(p.amount); }
            shown++;
        }
        return sb.length() == 0 ? "" : (" {" + sb + "}");
    }
    int energy(String id) { return actors.get(id).energy; }
    String cardDisplayName(String ownerId, String cardId) {
        Actor a = actors.get(ownerId);
        if (a == null) { return cardId; }
        AbstractCard c = find(a.player.hand, cardId);
        return c == null ? cardId : c.name;
    }

    /**
     * Runtime verification of all-players enemy effects across representative STS1 monsters:
     * damage, non-duplicated self-buffs/block, status cards, debuffs, SporeCloud death Vulnerable,
     * Surrounded pre-battle debuff, Looter gold theft, and Hexaghost BurnIncreaseAction.
     */
    static int validateAllPlayersEffectsRuntime() {
        int checks = 0;
        // 1) AcidSlime_M -> Slimed status card fanned out to BOTH A and B
        checks += verifySingleActionFanOut(
                new ActionFactory() {
                    @Override public AbstractGameAction create(Actor primary, AbstractMonster enemy) {
                        return new com.megacrit.cardcrawl.actions.common.MakeTempCardInDiscardAction(
                                new com.megacrit.cardcrawl.cards.status.Slimed(), 2);
                    }
                },
                "Slimed",
                new FanOutAssert() {
                    @Override public void check(ResumableVanillaCombatAdapter ad) {
                        if (ad.discardCount("A") != 2 || ad.discardCount("B") != 2) {
                            throw new IllegalStateException("Expected 2 Slimed in both discards: A="
                                    + ad.discardCount("A") + " B=" + ad.discardCount("B"));
                        }
                    }
                });
        // 2) Vulnerable debuff (justApplied=true preserved) fanned out to BOTH A and B
        checks += verifySingleActionFanOut(
                new ActionFactory() {
                    @Override public AbstractGameAction create(Actor primary, AbstractMonster enemy) {
                        return new com.megacrit.cardcrawl.actions.common.ApplyPowerAction(
                                primary.player, enemy, new com.megacrit.cardcrawl.powers.VulnerablePower(primary.player, 2, true), 2);
                    }
                },
                "Vulnerable",
                new FanOutAssert() {
                    @Override public void check(ResumableVanillaCombatAdapter ad) {
                        if (ad.powerAmount("A", "Vulnerable") != 2 || ad.powerAmount("B", "Vulnerable") != 2) {
                            throw new IllegalStateException("Expected Vulnerable=2 on both players: A="
                                    + ad.powerAmount("A", "Vulnerable") + " B=" + ad.powerAmount("B", "Vulnerable"));
                        }
                    }
                });
        // 3) Weak debuff fanned out
        checks += verifySingleActionFanOut(
                new ActionFactory() {
                    @Override public AbstractGameAction create(Actor primary, AbstractMonster enemy) {
                        return new com.megacrit.cardcrawl.actions.common.ApplyPowerAction(
                                primary.player, enemy, new com.megacrit.cardcrawl.powers.WeakPower(primary.player, 2, true), 2);
                    }
                },
                "Weak",
                new FanOutAssert() {
                    @Override public void check(ResumableVanillaCombatAdapter ad) {
                        if (ad.powerAmount("A", com.megacrit.cardcrawl.powers.WeakPower.POWER_ID) != 2
                                || ad.powerAmount("B", com.megacrit.cardcrawl.powers.WeakPower.POWER_ID) != 2) {
                            throw new IllegalStateException("Expected Weakened=2 on both players: A="
                                    + ad.powerAmount("A", com.megacrit.cardcrawl.powers.WeakPower.POWER_ID)
                                    + " B=" + ad.powerAmount("B", com.megacrit.cardcrawl.powers.WeakPower.POWER_ID));
                        }
                    }
                });
        // 4) SurroundedPower (SpireShield usePreBattleAction) fanned out to BOTH players
        checks += verifySingleActionFanOut(
                new ActionFactory() {
                    @Override public AbstractGameAction create(Actor primary, AbstractMonster enemy) {
                        return new com.megacrit.cardcrawl.actions.common.ApplyPowerAction(
                                primary.player, enemy, new com.megacrit.cardcrawl.powers.SurroundedPower(primary.player));
                    }
                },
                "Surrounded",
                new FanOutAssert() {
                    @Override public void check(ResumableVanillaCombatAdapter ad) {
                        if (!ad.actors.get("A").player.hasPower("Surrounded")
                                || !ad.actors.get("B").player.hasPower("Surrounded")) {
                            throw new IllegalStateException("Expected Surrounded on both players");
                        }
                    }
                });
        // 5) ConstrictedPower (SpireGrowth) fanned out
        checks += verifySingleActionFanOut(
                new ActionFactory() {
                    @Override public AbstractGameAction create(Actor primary, AbstractMonster enemy) {
                        return new com.megacrit.cardcrawl.actions.common.ApplyPowerAction(
                                primary.player, enemy, new com.megacrit.cardcrawl.powers.ConstrictedPower(primary.player, enemy, 10), 10);
                    }
                },
                "Constricted",
                new FanOutAssert() {
                    @Override public void check(ResumableVanillaCombatAdapter ad) {
                        if (ad.powerAmount("A", "Constricted") != 10 || ad.powerAmount("B", "Constricted") != 10) {
                            throw new IllegalStateException("Expected Constricted=10 on both players");
                        }
                    }
                });
        // 6) MakeTempCardInDrawPileAction (CorruptHeart / Sentry Dazed) fanned out
        checks += verifySingleActionFanOut(
                new ActionFactory() {
                    @Override public AbstractGameAction create(Actor primary, AbstractMonster enemy) {
                        return new com.megacrit.cardcrawl.actions.common.MakeTempCardInDrawPileAction(
                                new com.megacrit.cardcrawl.cards.status.Dazed(), 2, true, true);
                    }
                },
                "Dazed",
                new FanOutAssert() {
                    @Override public void check(ResumableVanillaCombatAdapter ad) {
                        if (ad.drawCount("A") != 2 || ad.drawCount("B") != 2) {
                            throw new IllegalStateException("Expected 2 Dazed in both draw piles: A="
                                    + ad.drawCount("A") + " B=" + ad.drawCount("B"));
                        }
                    }
                });
        // 7) Looter DamageAction with goldAmount steals gold from BOTH players
        checks += verifyGoldTheftFanOut();
        // 8) BurnIncreaseAction (Hexaghost) upgrades Burn in BOTH players' discard piles
        checks += verifyBurnUpgradeFanOut();
        // 9) SporeCloudPower onDeath fans out Vulnerable 2 to BOTH players
        checks += verifySporeCloudFanOut();
        // 10) JawWorm Bellow self-buff (Strength + Block) is NOT duplicated
        checks += verifySelfBuffNotDuplicated();
        return checks;
    }

    private interface ActionFactory { AbstractGameAction create(Actor primary, AbstractMonster enemy); }
    private interface FanOutAssert { void check(ResumableVanillaCombatAdapter ad); }

    private static ResumableVanillaCombatAdapter makeAllPlayersProbeAdapter() {
        io.spirecoop.core.RunRngSet rng = io.spirecoop.core.RunRngSet.initial(777777L);
        io.spirecoop.core.PlayerSyncSnapshot a = new io.spirecoop.core.PlayerSyncSnapshot(
                "A", "IRONCLAD", 80, 80, 100, 0, 3, 5, 3, 75, false, false, false,
                java.util.Collections.<io.spirecoop.core.PlayerSyncSnapshot.CardEntry>emptyList(),
                java.util.Collections.<io.spirecoop.core.PlayerSyncSnapshot.RelicEntry>emptyList(),
                java.util.Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"),
                io.spirecoop.core.PlayerRngSet.initial(777777L, "A"));
        io.spirecoop.core.PlayerSyncSnapshot b = new io.spirecoop.core.PlayerSyncSnapshot(
                "B", "THE_SILENT", 70, 70, 100, 0, 3, 5, 3, 75, false, false, false,
                java.util.Collections.<io.spirecoop.core.PlayerSyncSnapshot.CardEntry>emptyList(),
                java.util.Collections.<io.spirecoop.core.PlayerSyncSnapshot.RelicEntry>emptyList(),
                java.util.Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"),
                io.spirecoop.core.PlayerRngSet.initial(777777L, "B"));
        io.spirecoop.core.CombatStateSynchronizer sync = new io.spirecoop.core.CombatStateSynchronizer(
                "probe", java.util.Arrays.asList("A", "B"), "A", true);
        io.spirecoop.core.CombatStateSynchronizer.SyncEmission em = sync.startSync(a, rng);
        sync.onSyncPlayerDataReceived(em.epoch, b);
        io.spirecoop.core.CombatStateSynchronizer.SyncedCombatSetup setup = sync.consumeCompletedSync();
        return new ResumableVanillaCombatAdapter(setup, "Cultist", null, false, 0);
    }

    private static void drainAllActors(ResumableVanillaCombatAdapter ad) {
        // BurnIncreaseAction (1.5s) + ShowCardAndAddToDiscardEffect (1.5s) = 3.0s total;
        // inside one fast frame Gdx deltaTime can be <0.001s, so allow 20000 virtual ticks.
        for (int step = 0; step < 20000; step++) {
            boolean allIdle = true;
            for (Actor a : ad.actors.values()) {
                try (ActorScope ignored = ad.new ActorScope(a)) {
                    if (!ad.idle(a)) {
                        a.manager.update();
                        updateCardEffects(a);
                        a.souls.update();
                        if (!ad.idle(a)) { allIdle = false; }
                    }
                }
            }
            if (allIdle) { return; }
        }
        throw new IllegalStateException("All-players probe adapter did not become idle (dt="
                + com.badlogic.gdx.Gdx.graphics.getDeltaTime() + ")");
    }

    private static int verifySingleActionFanOut(ActionFactory factory, String label, FanOutAssert assertion) {
        ResumableVanillaCombatAdapter ad = makeAllPlayersProbeAdapter();
        Actor primary = ad.actorAt(0);
        try (ActorScope ignored = ad.new ActorScope(primary)) {
            AbstractGameAction act = factory.create(primary, ad.enemy);
            java.util.Set<AbstractGameAction> pre = snapshotActionSet(primary.manager.actions);
            primary.manager.addToBottom(act);
            ad.fanOutMonsterPlayerActions(primary, pre, false);
        }
        drainAllActors(ad);
        assertion.check(ad);
        return 1;
    }

    private static int verifyGoldTheftFanOut() {
        ResumableVanillaCombatAdapter ad = makeAllPlayersProbeAdapter();
        Actor primary = ad.actorAt(0);
        try (ActorScope ignored = ad.new ActorScope(primary)) {
            com.megacrit.cardcrawl.cards.DamageInfo info =
                    new com.megacrit.cardcrawl.cards.DamageInfo(ad.enemy, 5, com.megacrit.cardcrawl.cards.DamageInfo.DamageType.NORMAL);
            info.applyPowers(ad.enemy, primary.player);
            com.megacrit.cardcrawl.actions.common.DamageAction steal =
                    new com.megacrit.cardcrawl.actions.common.DamageAction(primary.player, info, 15);
            java.util.Set<AbstractGameAction> pre = snapshotActionSet(primary.manager.actions);
            primary.manager.addToBottom(steal);
            ad.fanOutMonsterPlayerActions(primary, pre, false);
        }
        drainAllActors(ad);
        if (ad.actorAt(0).player.gold != 85 || ad.actorAt(1).player.gold != 85) {
            throw new IllegalStateException("Expected Looter gold theft from BOTH players: A="
                    + ad.actorAt(0).player.gold + " B=" + ad.actorAt(1).player.gold);
        }
        if (ad.health("A") != 75 || ad.health("B") != 65) {
            throw new IllegalStateException("Expected Looter damage on BOTH players: A="
                    + ad.health("A") + " B=" + ad.health("B"));
        }
        return 1;
    }

    private static int verifyBurnUpgradeFanOut() {
        ResumableVanillaCombatAdapter ad = makeAllPlayersProbeAdapter();
        ad.actorAt(0).player.discardPile.addToBottom(new com.megacrit.cardcrawl.cards.status.Burn());
        ad.actorAt(1).player.discardPile.addToBottom(new com.megacrit.cardcrawl.cards.status.Burn());
        Actor primary = ad.actorAt(0);
        try (ActorScope ignored = ad.new ActorScope(primary)) {
            java.util.Set<AbstractGameAction> pre = snapshotActionSet(primary.manager.actions);
            primary.manager.addToBottom(new com.megacrit.cardcrawl.actions.unique.BurnIncreaseAction());
            ad.fanOutMonsterPlayerActions(primary, pre, false);
        }
        drainAllActors(ad);
        if (!ad.actorAt(0).player.discardPile.group.get(0).upgraded
                || !ad.actorAt(1).player.discardPile.group.get(0).upgraded) {
            throw new IllegalStateException("Expected BurnIncreaseAction to upgrade Burn for BOTH players");
        }
        return 1;
    }

    private static int verifySporeCloudFanOut() {
        ResumableVanillaCombatAdapter ad = makeAllPlayersProbeAdapter();
        Actor primary = ad.actorAt(0);
        // Add a second living monster so ApplyPowerAction does not skip as end-of-combat
        try (ActorScope ignored = ad.new ActorScope(primary)) {
            AbstractMonster survivor = new LouseNormal(1050.0f, 300.0f);
            ad.addEnemy("enemy/1", survivor, 15);
            ad.room.monsters = new MonsterGroup(ad.enemies.values().toArray(new AbstractMonster[ad.enemies.size()]));
            survivor.init();
            survivor.createIntent();
            ad.enemy.isDying = true;
            java.util.Set<AbstractGameAction> pre = snapshotActionSet(primary.manager.actions);
            primary.manager.addToTop(new com.megacrit.cardcrawl.actions.common.ApplyPowerAction(
                    primary.player, ad.enemy, new com.megacrit.cardcrawl.powers.VulnerablePower(primary.player, 2, true), 2));
            ad.fanOutDeadMonsterPowers(primary, pre);
        }
        drainAllActors(ad);
        if (ad.powerAmount("A", "Vulnerable") != 2 || ad.powerAmount("B", "Vulnerable") != 2) {
            throw new IllegalStateException("Expected SporeCloud death Vulnerable=2 on BOTH players: A="
                    + ad.powerAmount("A", "Vulnerable") + " B=" + ad.powerAmount("B", "Vulnerable"));
        }
        return 1;
    }

    private static int verifySelfBuffNotDuplicated() {
        ResumableVanillaCombatAdapter ad = makeAllPlayersProbeAdapter();
        Actor primary = ad.actorAt(0);
        try (ActorScope ignored = ad.new ActorScope(primary)) {
            java.util.Set<AbstractGameAction> pre = snapshotActionSet(primary.manager.actions);
            primary.manager.addToBottom(new com.megacrit.cardcrawl.actions.common.ApplyPowerAction(
                    ad.enemy, ad.enemy, new com.megacrit.cardcrawl.powers.StrengthPower(ad.enemy, 3), 3));
            primary.manager.addToBottom(new com.megacrit.cardcrawl.actions.common.GainBlockAction(ad.enemy, ad.enemy, 6));
            ad.fanOutMonsterPlayerActions(primary, pre, false);
        }
        drainAllActors(ad);
        if (ad.enemyPowerAmount("enemy/0", "Strength") != 3 || ad.enemyBlock("enemy/0") != 6) {
            throw new IllegalStateException("Enemy self-buff duplicated! Str="
                    + ad.enemyPowerAmount("enemy/0", "Strength") + " Blk=" + ad.enemyBlock("enemy/0"));
        }
        return 1;
    }
    int energyMaster(String id) { return actors.get(id).player.energy.energyMaster; }
    int block(String id) { return actors.get(id).player.currentBlock; }
    int health(String id) { return actors.get(id).player.currentHealth; }
    int maxHealth(String id) { return actors.get(id).player.maxHealth; }
    int handCount(String id) { return actors.get(id).player.hand.size(); }
    int drawCount(String id) { return actors.get(id).player.drawPile.size(); }
    int discardCount(String id) { return actors.get(id).player.discardPile.size(); }
    int exhaustCount(String id) { return actors.get(id).player.exhaustPile.size(); }
    boolean discarded(String owner, String card) { return find(actors.get(owner).player.discardPile, card) != null; }
    boolean ended(String id) { return actors.get(id).ended; }
    int round() { return round; }
    boolean won() { return victory; }
    boolean defeated() { return defeat; }
    boolean finished() { return victory || defeat; }
    boolean hasPlayer(String id) { return actors.containsKey(id); }
    int playerCount() { return actors.size(); }
    List<String> playerIds() { return new ArrayList<String>(actors.keySet()); }
    String playerClassName(String id) { return actors.get(id).player.chosenClass.name(); }
    int monsterPreparations() { return monsterPreparations; }
    String stanceId(String id) { return actors.get(id).player.stance == null ? "NONE" : actors.get(id).player.stance.ID; }
    int filledOrbs(String id) {
        int count = 0;
        for (AbstractOrb orb : actors.get(id).player.orbs) {
            if (orb.ID != null && !"Empty".equals(orb.ID)) { count++; }
        }
        return count;
    }
    String firstOrbId(String id) {
        List<AbstractOrb> orbs = actors.get(id).player.orbs;
        return orbs.isEmpty() || orbs.get(0).ID == null ? "Empty" : orbs.get(0).ID;
    }
    int potionSlots(String id) { return actors.get(id).player.potions.size(); }
    boolean potionEmpty(String id, int slot) { return actors.get(id).player.potions.get(slot) instanceof PotionSlot; }
    String potionName(String id, int slot) { AbstractPotion p = actors.get(id).player.potions.get(slot); return p instanceof PotionSlot ? "空" : p.name; }
    boolean potionNeedsTarget(String id, int slot) { return actors.get(id).player.potions.get(slot).targetRequired; }
    boolean canUsePotion(String owner, int slot) {
        Actor actor = actors.get(owner);
        if (actor.ended || finished() || !alive(actor) || isOwnerSuspended(owner)) { return false; }
        AbstractPotion p = actor.player.potions.get(slot);
        if (p instanceof PotionSlot) { return false; }
        try (ActorScope ignored = new ActorScope(actor)) { return p.canUse(); }
    }
    List<String> handIds(String id) {
        List<String> result = new ArrayList<String>();
        for (AbstractCard card : actors.get(id).player.hand.group) { result.add(identity(card)); }
        return result;
    }
    boolean cardNeedsTarget(String owner, String cardId) {
        AbstractCard c = find(actors.get(owner).player.hand, cardId);
        return c != null && c.target == AbstractCard.CardTarget.ENEMY;
    }
    boolean canPlay(String owner, String cardId, String targetId) {
        Actor actor = actors.get(owner);
        if (actor.ended || finished() || !alive(actor) || isOwnerSuspended(owner)) { return false; }
        try (ActorScope ignored = new ActorScope(actor)) {
            AbstractCard card = find(actor.player.hand, cardId);
            if (card == null) { return false; }
            AbstractMonster target = card.target == AbstractCard.CardTarget.ENEMY ? enemies.get(targetId) : null;
            if (card.target == AbstractCard.CardTarget.ENEMY && !monsterAlive(target)) { return false; }
            return card.canUse(actor.player, target);
        }
    }
    String automaticPlayCard(String owner, String targetId) {
        Actor actor = actors.get(owner);
        if (actor.ended || finished() || !alive(actor) || isOwnerSuspended(owner)) { return null; }
        try (ActorScope ignored = new ActorScope(actor)) {
            AbstractMonster target = enemies.get(targetId);
            for (AbstractCard card : actor.player.hand.group) {
                AbstractMonster t = card.target == AbstractCard.CardTarget.ENEMY ? target : null;
                if (card.type == AbstractCard.CardType.ATTACK && card.canUse(actor.player, t)) { return identity(card); }
            }
            for (AbstractCard card : actor.player.hand.group) {
                AbstractMonster t = card.target == AbstractCard.CardTarget.ENEMY ? target : null;
                if (card.type == AbstractCard.CardType.SKILL && card.canUse(actor.player, t)) { return identity(card); }
            }
        }
        return null;
    }
    String lastEnemyTarget() { return lastEnemyTarget; }
    int lastEnemyBlockLoss() { return lastEnemyBlockLoss; }
    boolean actorIdle(String id) {
        Actor actor = actors.get(id);
        try (ActorScope ignored = new ActorScope(actor)) { return idle(actor); }
    }

    private void put(String name, Object value) {
        globals.put(field(AbstractDungeon.class, name), value);
    }

    private static Field field(Class<?> type, String name) {
        try {
            Field f = type.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(type.getName() + "." + name, e);
        }
    }

    private static java.lang.reflect.Method updateHealthBarMethod;
    private static void invokeUpdateHealthBar(com.megacrit.cardcrawl.core.AbstractCreature c) {
        if (c == null) { return; }
        try {
            if (updateHealthBarMethod == null) {
                updateHealthBarMethod = com.megacrit.cardcrawl.core.AbstractCreature.class.getDeclaredMethod("updateHealthBar");
                updateHealthBarMethod.setAccessible(true);
            }
            updateHealthBarMethod.invoke(c);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to update creature health bar", e);
        }
    }

    private static final class ActionContext {
        final long actionId;
        final Actor owner;
        Actor executionActor;
        String phase;
        String lastOutcome;
        long choiceId;
        String choiceOwner = "";
        boolean choiceWaiting;
        boolean choiceConsumed;
        boolean suspended;
        boolean readyToComplete;

        ActionContext(long actionId, Actor owner, String phase, String lastOutcome) {
            this.actionId = actionId;
            this.owner = owner;
            this.executionActor = owner;
            this.phase = phase;
            this.lastOutcome = lastOutcome;
        }
    }

    private final class ActorScope implements AutoCloseable {
        private final Actor actor;
        private final GlobalScope scope;
        private final int oldEnergy;
        private final SoulGroup oldSouls;

        ActorScope(Actor owner) {
            actor = owner;
            LinkedHashMap<Field, Object> context = new LinkedHashMap<Field, Object>(globals);
            context.put(field(AbstractDungeon.class, "player"), owner.player);
            context.put(field(AbstractDungeon.class, "actionManager"), owner.manager);
            context.put(field(AbstractDungeon.class, "handCardSelectScreen"), owner.selection);
            context.put(field(AbstractDungeon.class, "gridSelectScreen"), owner.gridSelect);
            context.put(field(AbstractDungeon.class, "cardRewardScreen"), owner.cardReward);
            context.put(field(AbstractDungeon.class, "dynamicBanner"), owner.dynamicBanner);
            context.put(field(AbstractDungeon.class, "overlayMenu"), owner.overlay);
            context.put(field(AbstractDungeon.class, "topPanel"), owner.topPanel);
            context.put(field(AbstractDungeon.class, "isScreenUp"), owner.screenUp);
            context.put(field(AbstractDungeon.class, "screen"), owner.screen);
            context.put(field(AbstractDungeon.class, "effectList"), owner.effectList);
            context.put(field(AbstractDungeon.class, "effectsQueue"), owner.effectsQueue);
            context.put(field(AbstractDungeon.class, "topLevelEffects"), owner.topLevelEffects);
            context.put(field(AbstractDungeon.class, "topLevelEffectsQueue"), owner.topLevelEffectsQueue);
            context.putAll(owner.statistics);
            context.put(field(AbstractPlayer.class, "poisonKillCount"), poisonKills);
            context.put(field(DrawCardAction.class, "drawnCards"), owner.drawHistory);
            context.put(field(DiscardAction.class, "numDiscarded"), owner.discardedNumber);
            oldEnergy = EnergyPanel.totalCount;
            oldSouls = room.souls;
            scope = new GlobalScope(context);
            room.souls = owner.souls;
            EnergyPanel.totalCount = owner.energy;
        }

        @Override
        public void close() {
            try {
                poisonKills = AbstractPlayer.poisonKillCount;
                actor.energy = EnergyPanel.totalCount;
                actor.screenUp = AbstractDungeon.isScreenUp;
                actor.screen = AbstractDungeon.screen;
                actor.discardedNumber = DiscardAction.numDiscarded;
                for (Field f : actor.statistics.keySet()) {
                    actor.statistics.put(f, f.get(null));
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            } finally {
                EnergyPanel.totalCount = oldEnergy;
                room.souls = oldSouls;
                scope.close();
            }
        }
    }

    private static final class Actor {
        final String id;
        final AbstractPlayer player;
        final GameActionManager manager = new GameActionManager();
        SoulGroup souls = new SoulGroup();
        final HandCardSelectScreen selection = new HandCardSelectScreen();
        final GridCardSelectScreen gridSelect = new GridCardSelectScreen();
        final CardRewardScreen cardReward = new CardRewardScreen();
        final DynamicBanner dynamicBanner = new DynamicBanner();
        final ArrayList<AbstractGameEffect> effectList = new ArrayList<AbstractGameEffect>();
        final ArrayList<AbstractGameEffect> effectsQueue = new ArrayList<AbstractGameEffect>();
        final ArrayList<AbstractGameEffect> topLevelEffects = new ArrayList<AbstractGameEffect>();
        final ArrayList<AbstractGameEffect> topLevelEffectsQueue = new ArrayList<AbstractGameEffect>();
        final LinkedHashMap<Field, Object> statistics = new LinkedHashMap<Field, Object>();
        final ArrayList<AbstractCard> drawHistory = new ArrayList<AbstractCard>();
        final Map<java.util.UUID, String> deckIdentities = new java.util.HashMap<java.util.UUID, String>();
        OverlayMenu overlay;
        TopPanel topPanel;
        int energy = 3;
        int discardedNumber;
        int generatedCards;
        boolean ended;
        boolean screenUp;
        AbstractDungeon.CurrentScreen screen = AbstractDungeon.CurrentScreen.NONE;

        Actor(String id, AbstractPlayer player) {
            this.id = id;
            this.player = player;
            TreeMap<String, Field> sorted = new TreeMap<String, Field>();
            for (Field f : GameActionManager.class.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers())
                        && f.getType() == int.class) {
                    f.setAccessible(true);
                    sorted.put(f.getName(), f);
                }
            }
            for (Field f : sorted.values()) {
                statistics.put(f, "turn".equals(f.getName()) ? 1 : 0);
            }
        }
    }

    private static final class GlobalScope implements AutoCloseable {
        private final LinkedHashMap<Field, Object> previous = new LinkedHashMap<Field, Object>();

        GlobalScope(Map<Field, Object> values) {
            activeScopeDepth++;
            try {
                for (Map.Entry<Field, Object> entry : values.entrySet()) {
                    previous.put(entry.getKey(), entry.getKey().get(null));
                    entry.getKey().set(null, entry.getValue());
                }
            } catch (IllegalAccessException | RuntimeException e) {
                close();
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void close() {
            try {
                for (Map.Entry<Field, Object> entry : previous.entrySet()) {
                    entry.getKey().set(null, entry.getValue());
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            } finally {
                activeScopeDepth--;
            }
        }
    }
}
