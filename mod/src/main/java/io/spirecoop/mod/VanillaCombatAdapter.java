package io.spirecoop.mod;

import com.megacrit.cardcrawl.actions.GameActionManager;
import com.megacrit.cardcrawl.actions.common.DiscardAction;
import com.megacrit.cardcrawl.actions.common.DrawCardAction;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.cards.CardGroup;
import com.megacrit.cardcrawl.cards.CardQueueItem;
import com.megacrit.cardcrawl.cards.SoulGroup;
import com.megacrit.cardcrawl.cards.red.Bash;
import com.megacrit.cardcrawl.cards.red.Inflame;
import com.megacrit.cardcrawl.cards.green.Footwork;
import com.megacrit.cardcrawl.cards.green.DeadlyPoison;
import com.megacrit.cardcrawl.cards.green.Neutralize;
import com.megacrit.cardcrawl.helpers.CardLibrary;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import com.megacrit.cardcrawl.relics.BurningBlood;
import com.megacrit.cardcrawl.relics.SnakeRing;
import com.megacrit.cardcrawl.actions.common.GainEnergyAndEnableControlsAction;
import com.megacrit.cardcrawl.cards.green.BladeDance;
import com.megacrit.cardcrawl.cards.tempCards.Shiv;
import com.megacrit.cardcrawl.cards.red.Defend_Red;
import com.megacrit.cardcrawl.cards.red.Strike_Red;
import com.megacrit.cardcrawl.cards.green.Survivor;
import com.megacrit.cardcrawl.cards.green.Strike_Green;
import com.megacrit.cardcrawl.cards.green.Defend_Green;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.monsters.AbstractMonster;
import com.megacrit.cardcrawl.monsters.MonsterGroup;
import com.megacrit.cardcrawl.monsters.exordium.AcidSlime_S;
import com.megacrit.cardcrawl.powers.AbstractPower;
import com.megacrit.cardcrawl.random.Random;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.MonsterRoom;
import com.megacrit.cardcrawl.screens.select.HandCardSelectScreen;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import com.megacrit.cardcrawl.core.OverlayMenu;
import com.megacrit.cardcrawl.ui.panels.TopPanel;
import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.CardPlayInput;
import io.spirecoop.core.OrderedCommand;
import io.spirecoop.core.PlayerChoice;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Controlled integration fixture, NOT the general combat runtime. Runs original
 * card implementations through their original action manager. The closed content
 * set is intentional: unsupported actions fail instead of claiming compatibility.
 * All methods are called by ActionPump on the game thread.
 */
final class VanillaCombatAdapter implements AsyncActionAdapter {
    static final String SCOPE = "controlled-vanilla-card-chain";
    private final LinkedHashMap<String, Actor> actors = new LinkedHashMap<String, Actor>();
    private final LinkedHashMap<Field, Object> globals = new LinkedHashMap<Field, Object>();
    private final IdentityHashMap<AbstractCard, String> identities = new IdentityHashMap<AbstractCard, String>();
    private final MonsterRoom room = new MonsterRoom();
    private final MapRoomNode node = new MapRoomNode(0, 0);
    private AbstractMonster enemy;
    private final LinkedHashMap<String, AbstractMonster> enemies = new LinkedHashMap<String, AbstractMonster>();
    private int enemyTurnIndex, playerPhaseIndex;
    private Actor active;
    private long currentSequence;
    private boolean completed = true;
    private boolean choiceWaiting;
    private boolean choiceConsumed;
    private String phase = "PLAY";
    private int round = 1;
    private String lastEnemyTarget = "none";
    private int lastEnemyBlockLoss;
    private int beforeEnemyBlock;
    private final String fixture = System.getProperty("spirecoop.fixture", "basic");
    private int poisonKills;
    private boolean victory, defeat;
    private int revivedPlayers;
    private String lastOutcome = "APPLIED";
    private boolean battleStarted;
    private int monsterPreparations;
    private boolean starter() { return "starter".equals(fixture) || "starter-victory".equals(fixture); }

    VanillaCombatAdapter() {
        if (!"basic".equals(fixture) && !"generated".equals(fixture) && !"overflow".equals(fixture)
                && !"poison".equals(fixture) && !"poison-kill".equals(fixture) && !"targets".equals(fixture)
                && !"fallen".equals(fixture) && !"defeat".equals(fixture) && !"retarget".equals(fixture)
                && !"party3".equals(fixture) && !"party4".equals(fixture) && !"party4choice".equals(fixture) && !starter()) { throw new IllegalArgumentException("Unknown fixture"); }
        battleStarted=!starter();
        node.room = room;
        room.phase = AbstractRoom.RoomPhase.COMBAT;
        put("currMapNode", node);
        put("ascensionLevel", 0);
        put("isScreenUp", false);
        put("screen", AbstractDungeon.CurrentScreen.NONE);
        put("previousScreen", null);
        put("deathScreen", null);
        // Fresh isolated profiles otherwise open a modal shuffle tutorial mid-action.
        java.util.HashMap<String, Boolean> tips = new java.util.HashMap<String, Boolean>(com.megacrit.cardcrawl.helpers.TipTracker.tips);
        tips.put("SHUFFLE_TIP", true);
        tips.put("COMBAT_TIP", true);
        globals.put(field(com.megacrit.cardcrawl.helpers.TipTracker.class, "tips"), tips);
        put("effectList", new ArrayList<Object>());
        put("effectsQueue", new ArrayList<Object>());
        put("topLevelEffects", new ArrayList<Object>());
        put("topLevelEffectsQueue", new ArrayList<Object>());
        String[] rngNames = {"monsterRng", "mapRng", "eventRng", "merchantRng", "cardRng",
                "treasureRng", "relicRng", "potionRng", "monsterHpRng", "aiRng", "shuffleRng",
                "cardRandomRng", "miscRng"};
        for (int i = 0; i < rngNames.length; i++) { put(rngNames[i], new Random(20261112L + i)); }
        try (GlobalScope ignored = new GlobalScope(globals)) {
            enemy = new AcidSlime_S(800.0f, 300.0f, 0);
            // Test configuration, avoiding death/reward transitions in a menu-hosted fixture.
            enemy.currentHealth = "fallen".equals(fixture) ? 6 : "targets".equals(fixture) ? 10 : "poison-kill".equals(fixture) ? 13 : 100;
            enemy.maxHealth = enemy.currentHealth;
            if ("starter-victory".equals(fixture)) { enemy.currentHealth=enemy.maxHealth=1; }
            enemy.setMove((byte) 1, AbstractMonster.Intent.ATTACK, 3);
            enemies.put("enemy/0", enemy);
            if ("targets".equals(fixture) || "defeat".equals(fixture)) {
                AbstractMonster second = new AcidSlime_S(1050.0f, 300.0f, 0);
                second.currentHealth=second.maxHealth=100;
                second.setMove((byte)1, AbstractMonster.Intent.ATTACK, 3);
                enemies.put("enemy/1", second);
            }
            room.monsters = new MonsterGroup(enemies.values().toArray(new AbstractMonster[enemies.size()]));
            createActor("A");
            createActor("B");
            if ("party3".equals(fixture) || fixture.startsWith("party4")) { createActor("C"); }
            if (fixture.startsWith("party4")) { createActor("D"); }
        }
        if (starter()) {
            for (Actor actor : actors.values()) {
                try (ActorScope ignored = new ActorScope(actor)) {
                    int index=0;
                    for (String cardId : actor.player.getStartingDeck()) {
                        AbstractCard card=CardLibrary.getCopy(cardId);
                        String stableId=actor.id+"/deck/"+(index++);
                        identities.put(card,stableId); actor.deckIdentities.put(card.uuid,stableId);
                        actor.player.masterDeck.addToBottom(card);
                    }
                    actor.player.relics.add("A".equals(actor.id) ? new BurningBlood() : new SnakeRing());
                    EnergyPanel.totalCount=0;
                }
            }
            if ("starter-victory".equals(fixture)) { actors.get("A").player.currentHealth=2; }
        } else if ("party3".equals(fixture) || fixture.startsWith("party4")) {
            for (Actor actor : actors.values()) {
                boolean iron=actor.player.chosenClass==AbstractPlayer.PlayerClass.IRONCLAD;
                add(actor.id, actor.id+"/strike", iron ? new Strike_Red() : new Strike_Green());
                add(actor.id, actor.id+"/defend", iron ? new Defend_Red() : new Defend_Green());
            }
            if ("party4choice".equals(fixture)) { add("D", "D/survivor", new Survivor()); add("D", "D/spare", new Defend_Green()); }
        } else if ("fallen".equals(fixture) || "defeat".equals(fixture) || "retarget".equals(fixture)) {
            actors.get("A").player.currentHealth=2;
            if ("defeat".equals(fixture)) { actors.get("B").player.currentHealth=2; }
            add("A", "A/defend", new Defend_Red());
            add("B", "B/strike", new Strike_Green()); add("B", "B/defend", new Defend_Green());
        } else if ("targets".equals(fixture)) {
            add("A", "A/bash", new Bash()); add("A", "A/strike", new Strike_Red());
            add("B", "B/strike-left", new Strike_Green()); add("B", "B/strike-right", new Strike_Green());
            add("B", "B/defend", new Defend_Green());
        } else if ("poison".equals(fixture) || "poison-kill".equals(fixture)) {
            add("A", "A/bash", new Bash());
            add("A", "A/defend", new Defend_Red());
            add("B", "B/poison", new DeadlyPoison());
        } else if (!"basic".equals(fixture)) {
            add("A", "A/inflame", new Inflame());
            add("A", "A/strike", new Strike_Red());
            add("A", "A/defend", new Defend_Red());
            add("B", "B/footwork", new Footwork());
            add("B", "B/blade-dance", new BladeDance());
            add("B", "B/defend", new Defend_Green());
            if ("overflow".equals(fixture)) { for (int i=1;i<=7;i++) { add("B", "B/filler/"+i, new Strike_Green()); } }
        } else {
        add("A", "A/bash", new Bash());
        add("A", "A/defend", new Defend_Red());
        add("B", "B/strike", new Strike_Green());
        add("B", "B/defend", new Defend_Green());
        add("B", "B/survivor", new Survivor());
        add("B", "B/spare-1", new Strike_Green());
        add("B", "B/spare-2", new Defend_Green());
        }
        try (ActorScope ignored = new ActorScope(actors.get("A"))) { for (AbstractMonster monster : enemies.values()) { monster.createIntent(); } }
    }

    private void createActor(String id) {
        AbstractPlayer player = CardCrawlGame.characterManager
                .getCharacter(("A".equals(id) || "C".equals(id)) ? AbstractPlayer.PlayerClass.IRONCLAD : AbstractPlayer.PlayerClass.THE_SILENT).newInstance();
        // No relics, potions, or generated cards in this deliberately closed fixture.
        player.relics.clear();
        player.masterDeck.clear();
        player.hand.clear();
        player.drawPile.clear();
        player.discardPile.clear();
        player.exhaustPile.clear();
        player.limbo.clear();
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

    static byte[] cardPayload(String cardId) { return cardId.getBytes(StandardCharsets.UTF_8); }

    byte[] playPayload(String owner, String cardId) {
        AbstractCard card = find(actors.get(owner).player.hand, cardId);
        if (card == null) { throw new IllegalArgumentException("Card not in hand"); }
        return new CardPlayInput(cardId, card.target == AbstractCard.CardTarget.ENEMY ? "enemy/0" : "").encode();
    }

    @Override public void start(OrderedCommand ordered) {
        if (!completed) { throw new IllegalStateException("Previous action is unfinished"); }
        String intentType=ordered.getCommand().getType();
        if ("START_BATTLE".equals(intentType)) {
            if (!starter() || battleStarted || ordered.getGlobalSequence()!=1 || !"A".equals(ordered.getCommand().getPlayerId())
                    || ordered.getCommand().getPayload().length!=0) { throw new IllegalArgumentException("Invalid battle start"); }
            currentSequence=1; completed=false; battleStarted=true; playerPhaseIndex=0;
            preparePlayerBattle(); return;
        }
        if (!battleStarted) { throw new IllegalStateException("Battle has not started"); }
        if ("PLAY_CARD".equals(intentType)) { CardPlayInput.decode(ordered.getCommand().getPayload()); }
        else if (!"END_TURN".equals(intentType) || ordered.getCommand().getPayload().length!=0) { throw new IllegalArgumentException("Invalid battle intent"); }
        Actor intentOwner=actors.get(ordered.getCommand().getPlayerId());
        if (intentOwner==null) { throw new IllegalArgumentException("Unknown player"); }
        if (victory || defeat) {
            // An already submitted intent may arrive behind the killing blow.
            // Complete it as an explicit cancellation, with no further game mutations.
            String type = ordered.getCommand().getType();
            if (!actors.containsKey(ordered.getCommand().getPlayerId()) || !("PLAY_CARD".equals(type) || "END_TURN".equals(type))) {
                throw new IllegalArgumentException("Invalid finished-battle intent");
            }
            currentSequence = ordered.getGlobalSequence(); lastOutcome = "CANCELLED_BATTLE_FINISHED"; completed = false; return;
        }
        if (!alive(intentOwner)) {
            currentSequence=ordered.getGlobalSequence(); lastOutcome="CANCELLED_PLAYER_DEAD"; completed=false; return;
        }
        lastOutcome = "APPLIED";
        if ("END_TURN".equals(ordered.getCommand().getType())) {
            Actor owner = actors.get(ordered.getCommand().getPlayerId());
            if (owner == null || owner.ended || ordered.getCommand().getPayload().length != 0) {
                throw new IllegalArgumentException("Invalid end turn");
            }
            try (ActorScope ignored = new ActorScope(owner)) {
                if (!idle(owner)) { throw new IllegalStateException("Owner is busy"); }
                room.applyEndOfTurnRelics();
                room.applyEndOfTurnPreCardPowers();
                owner.player.applyEndOfTurnTriggers();
                owner.player.stance.onEndOfTurn();
                owner.manager.addToBottom(new DiscardAction(owner.player, owner.player, owner.player.hand.size(), true, true));
            }
            owner.ended = true; active = owner; currentSequence = ordered.getGlobalSequence();
            phase = "ENDING"; completed = false; choiceWaiting = false; choiceConsumed = false;
            return;
        }
        if (!"PLAY_CARD".equals(ordered.getCommand().getType())) {
            throw new IllegalArgumentException("Fixture supports PLAY_CARD only");
        }
        Actor owner = actors.get(ordered.getCommand().getPlayerId());
        if (owner == null || owner.ended) { throw new IllegalArgumentException("Unknown player or turn ended"); }
        CardPlayInput input = CardPlayInput.decode(ordered.getCommand().getPayload());
        AbstractCard card = find(owner.player.hand, input.getCardId());
        if (card == null || !(card instanceof Bash || card instanceof Strike_Red
                || card instanceof Defend_Red || card instanceof Survivor || card instanceof Strike_Green || card instanceof Defend_Green
                || card instanceof Neutralize || card instanceof DeadlyPoison || card instanceof Inflame || card instanceof Footwork || card instanceof BladeDance || card instanceof Shiv)) {
            throw new IllegalArgumentException("Unsupported card or card not in owner's hand");
        }
        try (ActorScope ignored = new ActorScope(owner)) {
            if (!idle(owner)) { throw new IllegalStateException("Owner has unfinished game actions"); }
            AbstractMonster target = enemies.get(input.getTargetId());
            if (card.target == AbstractCard.CardTarget.ENEMY) {
                if (target == null) { throw new IllegalArgumentException("Unknown enemy target"); }
                if (target.currentHealth <= 0 || target.isDying || target.isDead) {
                    currentSequence=ordered.getGlobalSequence(); lastOutcome="CANCELLED_TARGET_GONE"; completed=false; return;
                }
            } else if (!input.getTargetId().isEmpty()) { throw new IllegalArgumentException("Unexpected target for this card"); }
            owner.player.hand.applyPowers();
            card.calculateCardDamage(target);
            if (!card.canUse(owner.player, target)) { throw new IllegalArgumentException("Illegal card use"); }
            owner.manager.cardQueue.add(new CardQueueItem(card, target));
        }
        active = owner;
        currentSequence = ordered.getGlobalSequence();
        choiceWaiting = false;
        choiceConsumed = false;
        completed = false;
        phase = "PLAY";
    }

    @Override public Progress poll() {
        if (lastOutcome.startsWith("CANCELLED_") && !completed) { completed = true; return Progress.complete(); }
        if (active == null || completed) { throw new IllegalStateException("No running action"); }
        try (ActorScope ignored = new ActorScope(active)) {
            // The original action manager does not itself wait for hand selection.
            if (AbstractDungeon.isScreenUp) { return pendingChoice(); }
            active.manager.update();
            updateCardEffects();
            active.souls.update();
            if (AbstractDungeon.isScreenUp) { return pendingChoice(); }
            if (!idle(active)) { return Progress.running(); }
        }
        return advanceTurn();
    }

    /** Explicit team boundary; vanilla card, monster, power and draw actions still do their own work. */
    private Progress advanceTurn() {
        registerGeneratedCards();
        if ("BATTLE_START".equals(phase)) {
            if (++playerPhaseIndex<actors.size()) { preparePlayerBattle(); return Progress.running(); }
            playerPhaseIndex=0; phase="PLAY"; completed=true; return Progress.complete();
        }
        if ("VICTORY_HOOKS".equals(phase)) {
            if (++playerPhaseIndex<actors.size()) { victoryHooks(); return Progress.running(); }
            playerPhaseIndex=0; victory=true; phase="VICTORY"; completed=true; return Progress.complete();
        }
        if (!anyPlayerAlive()) { defeat=true; phase="DEFEAT"; completed=true; return Progress.complete(); }
        for (Actor actor : actors.values()) { if (!alive(actor)) { actor.ended=true; } }
        if (allEnemiesDefeated()) {
            if (starter()) { reviveBeforeVictory(); playerPhaseIndex=0; victoryHooks(); return Progress.running(); }
            reviveBeforeVictory(); victory=true; phase="VICTORY"; completed=true; return Progress.complete();
        }
        if ("ENDING".equals(phase) && livingPlayersEnded()) {
            enemyTurnIndex=0; return startNextMonster();
        }
        if ("MONSTER_START".equals(phase)) {
            AbstractMonster monster=monsterAt(enemyTurnIndex);
            if (monster.currentHealth<=0 || monster.isDying || monster.isDead) { enemyTurnIndex++; return startNextMonster(); }
            try (ActorScope ignored = new ActorScope(active)) { monster.applyPowers(); monster.takeTurn(); monster.applyTurnPowers(); }
            phase="MONSTER"; return Progress.running();
        }
        if ("MONSTER".equals(phase)) {
            lastEnemyBlockLoss=beforeEnemyBlock-active.player.currentBlock;
            try (ActorScope ignored = new ActorScope(active)) { monsterAt(enemyTurnIndex).createIntent(); }
            enemyTurnIndex++; return startNextMonster();
        }
        if ("MONSTERS_END".equals(phase)) { playerPhaseIndex=0; return endPlayerRound(); }
        if ("ROUND_PLAYERS".equals(phase)) {
            if (++playerPhaseIndex<actors.size()) { return endPlayerRound(); }
            playerPhaseIndex=0; startTurn(actorAt(0)); phase="START_PLAYERS"; return Progress.running();
        }
        if ("START_PLAYERS".equals(phase)) {
            if (++playerPhaseIndex<actors.size()) { startTurn(actorAt(playerPhaseIndex)); return Progress.running(); }
            round++; playerPhaseIndex=0;
            for (Actor actor : actors.values()) { actor.ended=!alive(actor); }
        }
        phase="PLAY"; completed=true; return Progress.complete();
    }
    private Actor actorAt(int index) { return new ArrayList<Actor>(actors.values()).get(index); }
    private void preparePlayerBattle() {
        active=actorAt(playerPhaseIndex);
        try (ActorScope ignored = new ActorScope(active)) {
            MonsterGroup shared=room.monsters;
            // These two starter relics have no atPreBattle effect. General relics need a narrower shared-hook bridge.
            if (playerPhaseIndex>0) { room.monsters=new MonsterGroup(new AbstractMonster[0]); }
            try { active.player.preBattlePrep(); if (playerPhaseIndex==0) { monsterPreparations++; } }
            finally { room.monsters=shared; }
            for (AbstractCard card : active.player.drawPile.group) {
                String id=active.deckIdentities.get(card.uuid);
                if (id==null) { throw new IllegalStateException("Unmapped native deck clone"); }
                identities.put(card,id);
            }
            active.manager.addToBottom(new GainEnergyAndEnableControlsAction(active.player.energy.energyMaster));
            active.player.applyStartOfCombatPreDrawLogic();
            active.manager.addToBottom(new DrawCardAction(active.player,active.player.gameHandSize));
            active.player.applyStartOfCombatLogic();
            active.player.applyStartOfTurnRelics();
            active.player.applyStartOfTurnPostDrawRelics();
            active.player.applyStartOfTurnCards();
            active.player.applyStartOfTurnPowers();
            active.player.applyStartOfTurnOrbs();
        }
        phase="BATTLE_START";
    }
    private void victoryHooks() {
        active=actorAt(playerPhaseIndex);
        try (ActorScope ignored = new ActorScope(active)) { active.player.onVictory(); }
        phase="VICTORY_HOOKS";
    }
    private Progress endPlayerRound() {
        active=actorAt(playerPhaseIndex);
        if (alive(active)) {
            try (ActorScope ignored = new ActorScope(active)) {
                for (AbstractPower power : active.player.powers) { power.atEndOfRound(); }
            }
        }
        phase="ROUND_PLAYERS"; return Progress.running();
    }

    private boolean alive(Actor actor) { return actor.player.currentHealth>0 && !actor.player.isDead && !actor.player.isDying; }
    private boolean anyPlayerAlive() { for (Actor actor : actors.values()) { if (alive(actor)) { return true; } } return false; }
    private Actor firstLivingPlayer() {
        for (Actor actor : actors.values()) { if (alive(actor)) { return actor; } }
        throw new IllegalStateException("No surviving player");
    }
    private boolean livingPlayersEnded() {
        for (Actor actor : actors.values()) { if (alive(actor) && !actor.ended) { return false; } }
        return true;
    }
    private void reviveBeforeVictory() {
        // Local STS2 v0.111.0 revives fallen teammates with one HP before combat-end hooks.
        for (Actor actor : actors.values()) {
            if (!alive(actor)) {
                try (ActorScope ignored = new ActorScope(actor)) {
                    actor.player.isDead=false; actor.player.isDying=false; actor.player.heal(1); revivedPlayers++;
                }
            }
        }
    }

    private boolean allEnemiesDefeated() {
        for (AbstractMonster monster : enemies.values()) { if (monster.currentHealth>0 && !monster.isDying && !monster.isDead) { return false; } }
        return true;
    }
    private AbstractMonster monsterAt(int index) { return new ArrayList<AbstractMonster>(enemies.values()).get(index); }
    private Progress startNextMonster() {
        while (enemyTurnIndex<enemies.size()) {
            AbstractMonster monster=monsterAt(enemyTurnIndex);
            if (monster.currentHealth<=0 || monster.isDying || monster.isDead) { enemyTurnIndex++; continue; }
            active=actorAt((round-1+enemyTurnIndex)%actors.size());
            if (!alive(active)) { active=firstLivingPlayer(); }
            lastEnemyTarget=active.id; beforeEnemyBlock=active.player.currentBlock;
            try (ActorScope ignored = new ActorScope(active)) { monster.applyStartOfTurnPowers(); }
            phase="MONSTER_START"; return Progress.running();
        }
        active=firstLivingPlayer();
        try (ActorScope ignored = new ActorScope(active)) {
            for (AbstractMonster monster : enemies.values()) {
                if (monster.currentHealth>0 && !monster.isDying && !monster.isDead) {
                    monster.applyEndOfTurnTriggers();
                    for (AbstractPower power : monster.powers) { power.atEndOfRound(); }
                }
            }
        }
        phase="MONSTERS_END"; return Progress.running();
    }

    private void startTurn(Actor actor) {
        active = actor;
        if (!alive(actor)) { return; }
        try (ActorScope ignored = new ActorScope(actor)) {
            actor.player.cardsPlayedThisTurn = 0;
            actor.manager.cardsPlayedThisTurn.clear();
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
            actor.manager.addToBottom(new DrawCardAction(actor.player, starter() ? actor.player.gameHandSize : 2, false));
            actor.player.applyStartOfTurnPostDrawRelics();
            actor.player.applyStartOfTurnPostDrawPowers();
        }
    }

    private Progress pendingChoice() {
        if (AbstractDungeon.screen != AbstractDungeon.CurrentScreen.HAND_SELECT || choiceConsumed
                || active.selection.numCardsToSelect != 1 || active.selection.upTo
                || active.selection.canPickZero) {
            throw new IllegalStateException("Unsupported choice screen");
        }
        choiceWaiting = true;
        return Progress.waitingForChoice(active.id, 1);
    }

    @Override public void resolveChoice(PlayerChoice choice) {
        if (!choiceWaiting || completed || !active.id.equals(choice.getPlayerId())
                || choice.getActionSequence() != currentSequence || choice.getChoiceId() != 1) {
            throw new IllegalArgumentException("Choice does not match current owner/action");
        }
        AbstractCard selected = find(active.player.hand, decode(choice.getPayload()));
        if (selected == null) { throw new IllegalArgumentException("Selected card not in owner's hand"); }
        try (ActorScope ignored = new ActorScope(active)) {
            if (AbstractDungeon.screen != AbstractDungeon.CurrentScreen.HAND_SELECT) {
                throw new IllegalStateException("Hand selection is not open");
            }
            active.player.hand.removeCard(selected);
            active.selection.selectedCards.addToBottom(selected);
            active.selection.numSelected = 1;
            // Original DiscardAction consumes selectedCards on the next update.
            active.selection.wereCardsRetrieved = false;
            AbstractDungeon.isScreenUp = false;
            AbstractDungeon.screen = AbstractDungeon.CurrentScreen.NONE;
            active.overlay.hideBlackScreen();
        }
        choiceWaiting = false;
        choiceConsumed = true;
    }

    private static boolean isCardEffect(com.megacrit.cardcrawl.vfx.AbstractGameEffect effect) {
        return effect instanceof com.megacrit.cardcrawl.vfx.cardManip.ShowCardAndAddToHandEffect
                || effect instanceof com.megacrit.cardcrawl.vfx.cardManip.ShowCardAndAddToDiscardEffect;
    }
    private static boolean hasCardEffects() {
        for (com.megacrit.cardcrawl.vfx.AbstractGameEffect effect : AbstractDungeon.effectList) {
            if (isCardEffect(effect)) { return true; }
        }
        return false;
    }
    private static void updateCardEffects() {
        // These effects can enqueue Souls; complete them under their owner before acknowledging.
        for (com.megacrit.cardcrawl.vfx.AbstractGameEffect effect :
                new ArrayList<com.megacrit.cardcrawl.vfx.AbstractGameEffect>(AbstractDungeon.effectList)) {
            if (isCardEffect(effect)) {
                effect.update();
                if (effect.isDone) { effect.dispose(); AbstractDungeon.effectList.remove(effect); }
            }
        }
    }

    private boolean idle(Actor actor) {
        GameActionManager manager = actor.manager;
        return manager.currentAction == null && manager.actions.isEmpty() && manager.preTurnActions.isEmpty()
                && manager.cardQueue.isEmpty() && manager.monsterQueue.isEmpty() && !manager.usingCard
                && manager.phase == GameActionManager.Phase.WAITING_ON_USER
                && actor.player.cardInUse == null && !AbstractDungeon.isScreenUp && !SoulGroup.isActive() && !hasCardEffects();
    }

    /** Canonical only for the documented closed fixture, not arbitrary vanilla combat. */
    @Override public byte[] canonicalBytes() {
        if (!completed) { throw new IllegalStateException("Snapshot before action completion"); }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeUTF(SCOPE + "/v10");
            out.writeUTF(fixture);
            out.writeLong(currentSequence);
            out.writeInt(round); out.writeUTF(phase); out.writeUTF(lastEnemyTarget); out.writeInt(lastEnemyBlockLoss);
            out.writeBoolean(victory); out.writeBoolean(defeat); out.writeInt(revivedPlayers); out.writeInt(enemyTurnIndex); out.writeInt(playerPhaseIndex);
            out.writeUTF(lastOutcome); out.writeInt(poisonKills);
            out.writeBoolean(battleStarted); out.writeInt(monsterPreparations);
            out.writeInt(actors.size());
            for (Actor actor : actors.values()) {
                try (ActorScope ignored = new ActorScope(actor)) {
                    if (!idle(actor)) { throw new IllegalStateException("Snapshot contains active work"); }
                    out.writeUTF(actor.id);
                    out.writeUTF(actor.player.chosenClass.name());
                    out.writeBoolean(actor.ended);
                    out.writeInt(actor.generatedCards);
                    out.writeInt(actor.player.currentHealth);
                    out.writeBoolean(actor.player.isDead); out.writeBoolean(actor.player.isDying);
                    out.writeBoolean(actor.player.isBloodied); out.writeInt(actor.player.lastDamageTaken);
                    out.writeInt(actor.player.damagedThisCombat);
                    out.writeInt(actor.player.maxHealth);
                    out.writeInt(actor.player.currentBlock);
                    out.writeInt(EnergyPanel.totalCount);
                    out.writeInt(actor.player.cardsPlayedThisTurn);
                    out.writeInt(actor.player.gameHandSize); out.writeInt(actor.player.energy.energyMaster);
                    out.writeInt(actor.player.relics.size());
                    for (AbstractRelic relic : actor.player.relics) {
                        if (relic.getClass()!=BurningBlood.class && relic.getClass()!=SnakeRing.class) { throw new IllegalStateException("Unsupported relic state"); }
                        out.writeUTF(relic.relicId); out.writeInt(relic.counter); out.writeBoolean(relic.usedUp); out.writeBoolean(relic.grayscale);
                    }
                    writePile(out,actor.player.masterDeck);
                    writePowers(out, actor.player.powers);
                    writePile(out, actor.player.hand);
                    writePile(out, actor.player.drawPile);
                    writePile(out, actor.player.discardPile);
                    writePile(out, actor.player.exhaustPile);
                    writePile(out, actor.player.limbo);
                    out.writeInt(actor.drawHistory.size());
                    for (AbstractCard card : actor.drawHistory) { out.writeUTF(identity(card)); }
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
            out.writeInt(enemies.size());
            for (Map.Entry<String,AbstractMonster> entry : enemies.entrySet()) {
                AbstractMonster monster=entry.getValue();
                out.writeUTF(entry.getKey()); out.writeUTF(monster.id);
                out.writeInt(monster.currentHealth); out.writeInt(monster.maxHealth); out.writeInt(monster.currentBlock);
                out.writeBoolean(monster.isDying); out.writeBoolean(monster.isDead);
                out.writeByte(monster.nextMove); out.writeUTF(monster.intent.name());
                out.writeInt(monster.moveHistory.size());
                for (Byte move : monster.moveHistory) { out.writeByte(move); }
                out.writeInt(monster.damage.size());
                for (com.megacrit.cardcrawl.cards.DamageInfo damage : monster.damage) { out.writeInt(damage.base); out.writeInt(damage.output); }
                writePowers(out, monster.powers);
            }
            int rngCount=0; for(Object value:globals.values()){if(value instanceof Random){rngCount++;}}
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
        } catch (IOException | IllegalAccessException exception) { throw new IllegalStateException(exception); }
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
            out.writeInt(card.magicNumber); out.writeBoolean(card.exhaust);
            out.writeBoolean(card.freeToPlayOnce); out.writeBoolean(card.isEthereal);
            out.writeBoolean(card.retain); out.writeBoolean(card.selfRetain);
        }
    }

    private void writePowers(DataOutputStream out, java.util.List<AbstractPower> powers) throws IOException {
        out.writeInt(powers.size());
        for (AbstractPower power : powers) {
            out.writeUTF(power.ID); out.writeInt(power.amount); out.writeUTF(creatureId(power.owner));
            if (power.getClass() == com.megacrit.cardcrawl.powers.VulnerablePower.class
                    || power.getClass() == com.megacrit.cardcrawl.powers.WeakPower.class) {
                try { out.writeBoolean(field(power.getClass(), "justApplied").getBoolean(power)); }
                catch (IllegalAccessException error) { throw new IllegalStateException(error); }
            } else if (power.getClass() == com.megacrit.cardcrawl.powers.PoisonPower.class) {
                try { out.writeUTF(creatureId((com.megacrit.cardcrawl.core.AbstractCreature)field(power.getClass(), "source").get(power))); }
                catch (IllegalAccessException error) { throw new IllegalStateException(error); }
            } else if (power.getClass() != com.megacrit.cardcrawl.powers.StrengthPower.class
                    && power.getClass() != com.megacrit.cardcrawl.powers.DexterityPower.class) {
                throw new IllegalStateException("Unsupported power state: " + power.ID);
            }
        }

    }

    private String creatureId(com.megacrit.cardcrawl.core.AbstractCreature creature) {
        for (Map.Entry<String,AbstractMonster> entry : enemies.entrySet()) { if (creature == entry.getValue()) { return entry.getKey(); } }
        for (Actor actor : actors.values()) { if (creature == actor.player) { return actor.id; } }
        throw new IllegalStateException("Unregistered power owner/source");
    }

    // Assign only at a settled game boundary, never from render order or random UUIDs.
    private void registerGeneratedCards() {
        for (Actor actor : actors.values()) {
            for (CardGroup pile : new CardGroup[]{actor.player.hand, actor.player.drawPile, actor.player.discardPile,
                    actor.player.exhaustPile, actor.player.limbo}) {
                for (AbstractCard card : pile.group) {
                    if (identities.containsKey(card)) { continue; }
                    if (!("generated".equals(fixture) || "overflow".equals(fixture)) || card.getClass() != Shiv.class || actor.generatedCards >= 1000) {
                        throw new IllegalStateException("Unsupported generated card: " + card.cardID);
                    }
                    identities.put(card, actor.id + "/generated/" + currentSequence + "/" + (++actor.generatedCards));
                }
            }
        }
    }

    private String identity(AbstractCard card) {
        String id = identities.get(card);
        if (id == null) { throw new IllegalStateException("Unregistered generated card"); }
        return id;
    }

    private AbstractCard find(CardGroup pile, String id) {
        for (AbstractCard card : pile.group) { if (identity(card).equals(id)) { return card; } }
        return null;
    }

    private static String decode(byte[] payload) {
        if (payload.length == 0 || payload.length > 128) { throw new IllegalArgumentException("Invalid card ID"); }
        String id = new String(payload, StandardCharsets.UTF_8);
        if (!java.util.Arrays.equals(payload, id.getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("Invalid UTF-8 card ID");
        }
        return id;
    }

    boolean hasPlayer(String id) { return actors.containsKey(id); }
    boolean started() { return battleStarted; }
    int playerCount() { return actors.size(); }
    int monsterPreparations() { return monsterPreparations; }
    int deckCount(String owner) { return actors.get(owner).player.masterDeck.size(); }
    void verifyStarterDeck(String owner) {
        Actor actor=actors.get(owner); java.util.Set<String> seen=new java.util.HashSet<String>();
        for (CardGroup pile : new CardGroup[]{actor.player.hand,actor.player.drawPile,actor.player.discardPile,actor.player.exhaustPile,actor.player.limbo}) {
            for (AbstractCard card : pile.group) {
                if (!seen.add(identity(card)) || !actor.deckIdentities.containsValue(identity(card))) { throw new IllegalStateException("Native deck identity lost/duplicated"); }
            }
        }
        if (seen.size()!=actor.player.masterDeck.size()) { throw new IllegalStateException("Native deck card lost"); }
    }
    int poisonAmount() { AbstractPower p = enemy.getPower("Poison"); return p == null ? 0 : p.amount; }
    int poisonKills() { return poisonKills; }
    int generatedCount(String id) { return actors.get(id).generatedCards; }
    int exhaustCount(String id) { return actors.get(id).player.exhaustPile.size(); }
    int powerAmount(String id, String power) {
        AbstractPower result = actors.get(id).player.getPower(power); return result == null ? 0 : result.amount;
    }
    int enemyHealth(String id) { return enemies.get(id).currentHealth; }
    String lastOutcome() { return lastOutcome; }
    int enemyHealth() { return enemy.currentHealth; }
    int energy(String id) { return actors.get(id).energy; }
    int block(String id) { return actors.get(id).player.currentBlock; }
    int discardCount(String id) { return actors.get(id).player.discardPile.size(); }
    boolean discarded(String owner, String card) { return find(actors.get(owner).player.discardPile, card) != null; }
    int vulnerable() { return enemy.hasPower("Vulnerable") ? enemy.getPower("Vulnerable").amount : 0; }
    int round() { return round; }
    int handCount(String id) { return actors.get(id).player.hand.size(); }
    int health(String id) { return actors.get(id).player.currentHealth; }
    int weak(String id) { AbstractPlayer p = actors.get(id).player; return p.hasPower("Weakened") ? p.getPower("Weakened").amount : 0; }
    String lastEnemyTarget() { return lastEnemyTarget; }
    int lastEnemyBlockLoss() { return lastEnemyBlockLoss; }
    boolean won() { return victory; }
    boolean defeated() { return defeat; }
    boolean finished() { return victory || defeat; }
    boolean alive(String owner) { return alive(actors.get(owner)); }
    int revivedCount() { return revivedPlayers; }
    boolean ended(String id) { return actors.get(id).ended; }
    java.util.List<String> handIds(String id) {
        java.util.List<String> result = new ArrayList<String>();
        for (AbstractCard card : actors.get(id).player.hand.group) { result.add(identity(card)); }
        return result;
    }
    String automaticCard(String id) {
        Actor actor = actors.get(id);
        try (ActorScope ignored = new ActorScope(actor)) {
            for (AbstractCard card : actor.player.hand.group) {
                if (card.type == AbstractCard.CardType.ATTACK && card.canUse(actor.player, enemy)) { return identity(card); }
            }
            for (AbstractCard card : actor.player.hand.group) {
                if ((card instanceof Defend_Red || card instanceof Defend_Green) && card.canUse(actor.player, null)) { return identity(card); }
            }
        }
        return null;
    }
    boolean canPlay(String owner, String cardId) {
        Actor actor = actors.get(owner);
        try (ActorScope ignored = new ActorScope(actor)) {
            AbstractCard card = find(actor.player.hand, cardId);
            return card != null && !actor.ended && !finished() && alive(actor) && card.canUse(actor.player,
                    card.target == AbstractCard.CardTarget.ENEMY ? enemy : null);
        }
    }
    void renderBattle(com.badlogic.gdx.graphics.g2d.SpriteBatch batch, String localOwner) {
        float width = com.megacrit.cardcrawl.core.Settings.WIDTH;
        float height = com.megacrit.cardcrawl.core.Settings.HEIGHT;
        for (Actor actor : actors.values()) {
            try (ActorScope ignored = new ActorScope(actor)) {
                actor.player.drawX = width * ("A".equals(actor.id) ? 0.20f : 0.40f);
                actor.player.drawY = height * 0.49f;
                actor.player.hb.move(actor.player.drawX, actor.player.drawY + actor.player.hb.height / 2);
                actor.player.healthHb.move(actor.player.drawX, actor.player.drawY - 20);
                actor.player.render(batch);
            }
        }
        try (ActorScope ignored = new ActorScope(actors.get(localOwner))) {
            enemy.drawX = width * 0.76f; enemy.drawY = height * 0.49f;
            enemy.hb.move(enemy.drawX, enemy.drawY + enemy.hb.height / 2);
            enemy.healthHb.move(enemy.drawX, enemy.drawY - 20);
            enemy.render(batch);
            int index = 0, count = actors.get(localOwner).player.hand.size();
            for (AbstractCard card : actors.get(localOwner).player.hand.group) {
                card.update();
                card.current_x = card.target_x = width * (0.5f + (index - (count - 1) / 2.0f) * 0.13f);
                card.current_y = card.target_y = height * 0.20f;
                card.drawScale = card.targetDrawScale = 0.55f;
                card.angle = card.targetAngle = 0;
                card.render(batch); index++;
            }
        }
    }

    private void put(String name, Object value) { globals.put(field(AbstractDungeon.class, name), value); }

    private static Field field(Class<?> type, String name) {
        try { Field f = type.getDeclaredField(name); f.setAccessible(true); return f; }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(type.getName() + "." + name, e); }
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
            context.put(field(AbstractDungeon.class, "overlayMenu"), owner.overlay);
            context.put(field(AbstractDungeon.class, "topPanel"), owner.topPanel);
            context.put(field(AbstractDungeon.class, "isScreenUp"), owner.screenUp);
            context.put(field(AbstractDungeon.class, "screen"), owner.screen);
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
        @Override public void close() {
            try {
                poisonKills = AbstractPlayer.poisonKillCount;
                actor.energy = EnergyPanel.totalCount;
                actor.screenUp = AbstractDungeon.isScreenUp;
                actor.screen = AbstractDungeon.screen;
                actor.discardedNumber = DiscardAction.numDiscarded;
                for (Field f : actor.statistics.keySet()) { actor.statistics.put(f, f.get(null)); }
            } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            finally { EnergyPanel.totalCount = oldEnergy; room.souls = oldSouls; scope.close(); }
        }
    }

    private static final class Actor {
        final String id;
        final AbstractPlayer player;
        final GameActionManager manager = new GameActionManager();
        final SoulGroup souls = new SoulGroup();
        final HandCardSelectScreen selection = new HandCardSelectScreen();
        final LinkedHashMap<Field, Object> statistics = new LinkedHashMap<Field, Object>();
        OverlayMenu overlay;
        TopPanel topPanel;
        int energy = 3;
        int discardedNumber;
        int generatedCards;
        boolean ended;
        final ArrayList<AbstractCard> drawHistory = new ArrayList<AbstractCard>();
        final Map<java.util.UUID,String> deckIdentities = new java.util.HashMap<java.util.UUID,String>();
        boolean screenUp;
        AbstractDungeon.CurrentScreen screen = AbstractDungeon.CurrentScreen.NONE;
        Actor(String id, AbstractPlayer player) {
            this.id = id;
            this.player = player;
            // Stable ordering, including static counters used by original card actions.
            java.util.TreeMap<String, Field> sorted = new java.util.TreeMap<String, Field>();
            for (Field f : GameActionManager.class.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers())
                        && f.getType() == int.class) { f.setAccessible(true); sorted.put(f.getName(), f); }
            }
            for (Field f : sorted.values()) { statistics.put(f, "turn".equals(f.getName()) ? 1 : 0); }
        }
    }

    /** Restore every swapped global even when a vanilla action throws. */
    private static final class GlobalScope implements AutoCloseable {
        private final LinkedHashMap<Field, Object> previous = new LinkedHashMap<Field, Object>();
        GlobalScope(Map<Field, Object> values) {
            try {
                for (Map.Entry<Field, Object> entry : values.entrySet()) {
                    previous.put(entry.getKey(), entry.getKey().get(null));
                    entry.getKey().set(null, entry.getValue());
                }
            } catch (IllegalAccessException | RuntimeException e) { close(); throw new IllegalStateException(e); }
        }
        @Override public void close() {
            try { for (Map.Entry<Field, Object> entry : previous.entrySet()) { entry.getKey().set(null, entry.getValue()); } }
            catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        }
    }
}
