package io.spirecoop.mod;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Bezier;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.dungeons.Exordium;
import com.megacrit.cardcrawl.dungeons.TheCity;
import com.megacrit.cardcrawl.helpers.FontHelper;
import com.megacrit.cardcrawl.helpers.Hitbox;
import com.megacrit.cardcrawl.helpers.ImageMaster;
import com.megacrit.cardcrawl.helpers.input.InputActionSet;
import com.megacrit.cardcrawl.helpers.input.InputHelper;
import com.megacrit.cardcrawl.monsters.MonsterGroup;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.MonsterRoomBoss;
import com.megacrit.cardcrawl.rooms.MonsterRoomElite;
import com.megacrit.cardcrawl.screens.DeathScreen;
import com.megacrit.cardcrawl.ui.buttons.EndTurnButton;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import com.megacrit.cardcrawl.ui.panels.PotionPopUp;
import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.CardPlayInput;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.CombatStateSynchronizer;
import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerQueueDriver;
import io.spirecoop.core.PlayerSyncSnapshot;
import io.spirecoop.core.PotionUseInput;
import io.spirecoop.core.RunRngSet;
import io.spirecoop.transport.RunWire;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bridges a live native STS1 combat room ({@code MonsterRoom} / {@code MonsterRoomElite} /
 * {@code MonsterRoomBoss}) into STS2-aligned {@link CombatStateSynchronizer} + multi-queue
 * {@link PlayerQueueDriver} + {@link ResumableVanillaCombatAdapter}, drives full mouse drag/click
 * card play, targeting arrow, native {@link EnergyPanel} &amp; {@link EndTurnButton}, then writes
 * post-combat player &amp; continuous {@link RunRngSet} state directly back into native
 * {@link AbstractDungeon} and opens STS1's genuine {@code CombatRewardScreen}.
 */
final class NativeCombatBridge {
    enum Phase {
        IDLE,
        SYNCING,
        FIGHTING
    }

    private static Field etbHbField;
    private static Field etbCurrentXField;
    private static Field etbCurrentYField;
    private static Field etbTargetXField;
    private static Field etbIsHiddenField;
    private static Field etbIsDisabledField;
    private static Field ppSlotField;
    private static Field ppHbTopField;
    private static Field ppHbBotField;
    private static Field ppPotionField;

    private final NativeCoopSession session;
    private Phase phase = Phase.IDLE;
    private AbstractRoom activeRoom;
    private MonsterGroup nativeMonsters;
    private boolean burningElite;
    private PlayerSyncSnapshot localPreCombatSnapshot;

    private long activeCombatId;
    private ResumableVanillaCombatAdapter adapter;
    private PlayerQueueDriver driver;
    private final Map<Long, PlayerActionQueues.Kind> boundaryKinds = new LinkedHashMap<Long, PlayerActionQueues.Kind>();
    private final Set<Long> myQueuedActions = new HashSet<Long>();
    private final List<String> combatCommittedHashes = new ArrayList<String>();
    private final List<String> recentCombatLog = new ArrayList<String>();

    private long clientSeq;
    private boolean startBattleSent;
    private long reportedAction;
    private long submittedChoiceAction;
    private int unconfirmedSubmits;
    private int committedCount;
    private String selectedEnemyId = "enemy/0";
    private boolean autoPilot;
    private int autoPilotPassUntilRound;
    private int combatsCompleted;

    // Interactive mouse drag / click-to-play state
    private String draggedCardId;
    private boolean dragMousePressed;
    private boolean dragMoved;
    private float dragStartX;
    private float dragStartY;
    private String hoveredEnemyId;

    private Texture pixel;
    private final Vector2 arrowP0 = new Vector2();
    private final Vector2 arrowP1 = new Vector2();
    private final Vector2 arrowP2 = new Vector2();
    private final Vector2 arrowPoint = new Vector2();

    NativeCombatBridge(NativeCoopSession session) {
        this.session = session;
    }

    boolean isActive() { return phase != Phase.IDLE; }
    Phase phase() { return phase; }
    ResumableVanillaCombatAdapter liveAdapter() { return phase == Phase.FIGHTING ? adapter : null; }
    int combatsCompleted() { return combatsCompleted; }
    List<String> combatCommittedHashes() { return combatCommittedHashes; }
    List<String> recentCombatLog() { return recentCombatLog; }
    void setAutoPilot(boolean enabled) { this.autoPilot = enabled; }
    void setAutoPilotPassUntilRound(int roundLimit) { this.autoPilotPassUntilRound = roundLimit; }

    /** Called by NativeCombatBridgePatch when a native MonsterRoom/Elite/Boss finishes rolling its monsters. */
    void onEnterNativeCombatRoom(AbstractRoom room, boolean isBurningElite) {
        if (phase != Phase.IDLE || room == null) {
            return;
        }
        this.activeRoom = room;
        this.nativeMonsters = room.monsters;
        this.burningElite = isBurningElite;
        this.phase = Phase.SYNCING;
        clearDragState();
        // Hold vanilla single-player room timer so single-player battle init never runs
        AbstractRoom.waitTimer = 10.0f;

        session.captureLocalPlayerRng();
        this.localPreCombatSnapshot = VanillaRngBridge.captureLocalPlayer(
                session.localPlayerId(), AbstractDungeon.player, session.localPlayerRng());
        CombatStateSynchronizer.SyncEmission em = session.synchronizer().startSync(
                localPreCombatSnapshot, session.isHost() ? session.runRng() : null);
        session.sendWire(RunWire.syncPlayerData(session.sessionId(), session.localPlayerId(),
                em.epoch, em.playerDataToSend.toBytes()));
        if (em.hostRngToBroadcast != null) {
            session.sendWire(RunWire.syncRng(session.sessionId(), session.localPlayerId(),
                    em.epoch, em.hostRngToBroadcast.toBytes()));
        }
        tryStartSyncedCombat();
    }

    /** Called by NativeCoopSession whenever SYNC_PLAYER_DATA or SYNC_RNG arrives. */
    void onSyncStateUpdated() {
        if (phase == Phase.SYNCING) {
            tryStartSyncedCombat();
        }
    }

    private void tryStartSyncedCombat() {
        if (!session.synchronizer().isSyncComplete()) {
            return;
        }
        CombatStateSynchronizer.SyncedCombatSetup setup = session.synchronizer().consumeCompletedSync();
        combatCommittedHashes.add("SYNC:" + setup.epoch + ":" + setup.syncHash);
        activeCombatId = setup.epoch;
        boundaryKinds.clear();
        myQueuedActions.clear();
        recentCombatLog.clear();
        clearDragState();
        clientSeq = 0;
        startBattleSent = false;
        reportedAction = 0;
        submittedChoiceAction = 0;
        unconfirmedSubmits = 0;
        committedCount = 0;

        adapter = new ResumableVanillaCombatAdapter(
                setup, null, nativeMonsters, burningElite, AbstractDungeon.ascensionLevel);
        driver = new PlayerQueueDriver(session.sessionId(), activeCombatId, session.roster(), 4096, 512, adapter);
        selectedEnemyId = adapter.firstLivingEnemyId();
        phase = Phase.FIGHTING;

        // Show STS1's genuine native combat panels (Energy Orb, Draw/Discard/Exhaust piles, End Turn Button)
        if (AbstractDungeon.overlayMenu != null) {
            AbstractDungeon.overlayMenu.showCombatPanels();
            if (AbstractDungeon.overlayMenu.endTurnButton != null) {
                AbstractDungeon.overlayMenu.endTurnButton.show();
                AbstractDungeon.overlayMenu.endTurnButton.disable();
            }
        }
        adapter.syncLocalDungeonVisuals(session.localPlayerId());
    }

    void onCombatEvent(PlayerActionQueues.Event ev) {
        if (phase != Phase.FIGHTING || driver == null || ev.combat != activeCombatId) {
            return;
        }
        if (ev.kind == PlayerActionQueues.Kind.ENQUEUE && ev.command != null) {
            String pid = ev.command.getPlayerId();
            if (session.localPlayerId().equals(pid)) {
                unconfirmedSubmits = Math.max(0, unconfirmedSubmits - 1);
                myQueuedActions.add(ev.action);
            }
            recordCombatToast(ev.command);
        } else if (ev.kind == PlayerActionQueues.Kind.COMPLETE) {
            myQueuedActions.remove(ev.action);
            if (submittedChoiceAction == ev.action) {
                submittedChoiceAction = 0L;
            }
        }
        if (ev.kind == PlayerActionQueues.Kind.PAUSE
                || ev.kind == PlayerActionQueues.Kind.COMPLETE
                || ev.kind == PlayerActionQueues.Kind.END_COMBAT) {
            boundaryKinds.put(ev.sequence, ev.kind);
        }
        driver.submit(ev);
    }

    void onCombatCommitted(long combatId, long seq, String hash) {
        if (phase != Phase.FIGHTING || combatId != activeCombatId) {
            return;
        }
        committedCount++;
        combatCommittedHashes.add("C" + combatId + ":" + seq + ":" + hash);
        ensureLivingTarget();
        if (boundaryKinds.get(seq) == PlayerActionQueues.Kind.END_COMBAT) {
            completeNativeCombat();
        }
    }

    void tick() {
        // Drain inbound TCP frames immediately before stepping combat to eliminate 1-frame latency!
        session.tick();
        if (phase == Phase.SYNCING) {
            AbstractRoom.waitTimer = 10.0f;
            tryStartSyncedCombat();
            return;
        }
        if (phase != Phase.FIGHTING || driver == null || adapter == null) {
            return;
        }
        AbstractRoom.waitTimer = 10.0f;
        long before = driver.acceptedEvent();
        driver.tick();
        long after = driver.acceptedEvent();
        if (after > before && boundaryKinds.containsKey(after)) {
            String hash = Checksums.sha256(driver.canonicalBytes());
            session.sendWire(RunWire.combatChecksum(session.sessionId(), session.localPlayerId(), activeCombatId, after, hash));
            reportedAction = 0;
        }
        long act = driver.activeAction();
        AsyncActionAdapter.Progress obs = driver.observation();
        if (act != 0 && obs != null && reportedAction != act) {
            if (obs.getStatus() == AsyncActionAdapter.Status.WAITING_CHOICE) {
                session.sendWire(RunWire.combatPauseReport(session.sessionId(), session.localPlayerId(), activeCombatId,
                        act, obs.getChoiceId(), obs.getOwnerId()));
                reportedAction = act;
            } else if (obs.getStatus() == AsyncActionAdapter.Status.COMPLETE) {
                session.sendWire(RunWire.combatCompleteReport(session.sessionId(), session.localPlayerId(), activeCombatId,
                        act, adapter.finished()));
                reportedAction = act;
            }
        }
        // Keep STS1's native Energy Orb, Draw/Discard/Exhaust piles, and TopPanel HP/Block synced every frame!
        adapter.syncLocalDungeonVisuals(session.localPlayerId());
        if (AbstractDungeon.overlayMenu != null && AbstractDungeon.overlayMenu.energyPanel != null
                && !AbstractDungeon.isScreenUp) {
            AbstractDungeon.overlayMenu.energyPanel.update();
        }

        if (!adapter.started()) {
            if (session.isHost() && !startBattleSent) {
                session.sendWire(RunWire.combatCommand(new Command(
                        session.sessionId(), session.localPlayerId(), ++clientSeq, "START_BATTLE", new byte[0])));
                startBattleSent = true;
                unconfirmedSubmits++;
            }
            return;
        }
        if (autoPilot) {
            driveAutoPilot();
        } else {
            driveInteractiveInput();
        }
    }

    boolean canLocalPlayerEndTurn() {
        if (phase != Phase.FIGHTING || adapter == null || !adapter.started() || adapter.finished()) {
            return false;
        }
        String me = session.localPlayerId();
        return !adapter.ended(me)
                && !adapter.isOwnerSuspended(me)
                && unconfirmedSubmits == 0
                && myQueuedActions.isEmpty()
                && adapter.actorIdle(me);
    }

    void submitEndTurn() {
        if (!canLocalPlayerEndTurn()) {
            return;
        }
        clearDragState();
        String me = session.localPlayerId();
        session.sendWire(RunWire.combatCommand(new Command(
                session.sessionId(), me, ++clientSeq, "END_TURN", new byte[0])));
        unconfirmedSubmits++;
    }

    boolean submitUsePotion(int slot, String targetId) {
        if (phase != Phase.FIGHTING || adapter == null || !adapter.started() || adapter.finished()) {
            return false;
        }
        String me = session.localPlayerId();
        if (adapter.ended(me) || adapter.isOwnerSuspended(me) || unconfirmedSubmits > 0 || !myQueuedActions.isEmpty()
                || !adapter.actorIdle(me) || slot < 0 || slot >= adapter.potionSlots(me)
                || !adapter.canUsePotion(me, slot)) {
            return false;
        }
        String resolvedTarget = adapter.potionNeedsTarget(me, slot)
                ? (targetId != null && adapter.enemyAlive(targetId) ? targetId : adapter.firstLivingEnemyId())
                : "";
        if (adapter.potionNeedsTarget(me, slot) && (resolvedTarget == null || !adapter.enemyAlive(resolvedTarget))) {
            return false;
        }
        clearDragState();
        session.sendWire(RunWire.combatCommand(new Command(session.sessionId(), me, ++clientSeq, "USE_POTION",
                new PotionUseInput(slot, resolvedTarget).encode())));
        unconfirmedSubmits++;
        return true;
    }

    /** Routes clicks on STS1's native TopPanel PotionPopUp through deterministic TCP USE_POTION. */
    boolean interceptNativePotionUse(PotionPopUp popup) {
        if (popup == null || popup.isHidden || autoPilot || phase != Phase.FIGHTING || adapter == null) {
            return false;
        }
        try {
            ensurePotionPopUpFields();
            int slot = ppSlotField.getInt(popup);
            Hitbox hbTop = (Hitbox) ppHbTopField.get(popup);
            Hitbox hbBot = (Hitbox) ppHbBotField.get(popup);
            com.megacrit.cardcrawl.potions.AbstractPotion p =
                    (com.megacrit.cardcrawl.potions.AbstractPotion) ppPotionField.get(popup);
            if (popup.targetMode) {
                if (InputHelper.justClickedLeft) {
                    String hitEnemy = adapter.hitTestEnemy(InputHelper.mX, InputHelper.mY);
                    if (hitEnemy != null && adapter.enemyAlive(hitEnemy)) {
                        InputHelper.justClickedLeft = false;
                        submitUsePotion(slot, hitEnemy);
                        popup.close();
                        return true;
                    }
                    popup.close();
                    return true;
                }
                if (InputHelper.justClickedRight) {
                    InputHelper.justClickedRight = false;
                    popup.close();
                    return true;
                }
                return false;
            }
            if (InputHelper.justClickedLeft && hbTop != null && hbTop.hovered) {
                InputHelper.justClickedLeft = false;
                if (p != null && p.targetRequired) {
                    popup.targetMode = true;
                    return true;
                }
                submitUsePotion(slot, "");
                popup.close();
                return true;
            }
            if (InputHelper.justClickedLeft && hbBot != null && hbBot.hovered) {
                // Prevent local-only potion discard during synced co-op combat (would desync snapshot)
                InputHelper.justClickedLeft = false;
                popup.close();
                addToast("Discard potions outside combat.");
                return true;
            }
            return false;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    private void recordCombatToast(Command cmd) {
        if (adapter == null) { return; }
        String type = cmd.getType();
        if ("START_BATTLE".equals(type)) { return; }
        String pid = cmd.getPlayerId();
        if ("END_TURN".equals(type)) {
            addToast(pid + " ended turn");
        } else if ("PLAY_CARD".equals(type)) {
            try {
                CardPlayInput in = CardPlayInput.decode(cmd.getPayload());
                String name = adapter.cardDisplayName(pid, in.getCardId());
                addToast(pid + ": " + name);
            } catch (RuntimeException ignored) { }
        } else if ("USE_POTION".equals(type)) {
            try {
                PotionUseInput in = PotionUseInput.decode(cmd.getPayload());
                addToast(pid + ": " + adapter.potionName(pid, in.getSlot()));
            } catch (RuntimeException ignored) { }
        }
    }

    private void addToast(String msg) {
        recentCombatLog.add(msg);
        while (recentCombatLog.size() > 4) {
            recentCombatLog.remove(0);
        }
    }

    private static void ensurePotionPopUpFields() throws NoSuchFieldException {
        if (ppSlotField == null) {
            ppSlotField = PotionPopUp.class.getDeclaredField("slot");
            ppSlotField.setAccessible(true);
            ppHbTopField = PotionPopUp.class.getDeclaredField("hbTop");
            ppHbTopField.setAccessible(true);
            ppHbBotField = PotionPopUp.class.getDeclaredField("hbBot");
            ppHbBotField.setAccessible(true);
            ppPotionField = PotionPopUp.class.getDeclaredField("potion");
            ppPotionField.setAccessible(true);
        }
    }

    /**
     * Drives STS1's genuine bottom-right {@link EndTurnButton} during active co-op combat:
     * keeps it visible/animated/clickable, reflects "End Turn" / "Waiting..." / "Enemy Turn",
     * and routes clicks (and the E hotkey) directly into {@link #submitEndTurn()} without
     * invoking single-player {@code callEndTurnEarlySequence()}.
     */
    void updateNativeEndTurnButton(EndTurnButton btn) {
        if (btn == null) { return; }
        try {
            ensureEndTurnButtonFields();
            if (phase == Phase.SYNCING) {
                btn.enabled = false;
                etbIsDisabledField.setBoolean(btn, true);
                btn.updateText("Syncing...");
                return;
            }
            etbIsHiddenField.setBoolean(btn, false);
            float curX = etbCurrentXField.getFloat(btn);
            float tgtX = etbTargetXField.getFloat(btn);
            float curY = etbCurrentYField.getFloat(btn);
            if (curX != tgtX) {
                curX = MathUtils.lerp(curX, tgtX, Gdx.graphics.getDeltaTime() * 9.0f);
                if (Math.abs(curX - tgtX) < Settings.UI_SNAP_THRESHOLD) {
                    curX = tgtX;
                }
                etbCurrentXField.setFloat(btn, curX);
            }
            Hitbox hb = (Hitbox) etbHbField.get(btn);
            if (hb != null) {
                hb.move(curX, curY);
                hb.update();
            }
            boolean canEnd = canLocalPlayerEndTurn();
            boolean screenBlocking = AbstractDungeon.isScreenUp || draggedCardId != null;
            boolean clickable = canEnd && !screenBlocking;
            btn.enabled = clickable;
            etbIsDisabledField.setBoolean(btn, !clickable);
            btn.isGlowing = clickable && hasNoPlayableCards();
            btn.isWarning = false;

            if (adapter != null && adapter.started()) {
                String me = session.localPlayerId();
                if (adapter.ended(me)) {
                    boolean allEnded = true;
                    for (String pid : session.roster()) {
                        if (!adapter.ended(pid)) { allEnded = false; break; }
                    }
                    btn.updateText(allEnded ? EndTurnButton.ENEMY_TURN_MSG : "Waiting...");
                } else {
                    btn.updateText(EndTurnButton.END_TURN_MSG);
                }
            } else {
                btn.updateText("Dealing...");
            }

            if (clickable && !autoPilot) {
                boolean mouseClick = hb != null && (hb.clicked || (hb.hovered && InputHelper.justClickedLeft));
                boolean keyEnd = (InputActionSet.endTurn != null && InputActionSet.endTurn.isJustPressed())
                        || (Gdx.input != null && Gdx.input.isKeyJustPressed(Input.Keys.E));
                if (mouseClick || keyEnd) {
                    if (hb != null) {
                        hb.clicked = false;
                        hb.hovered = false;
                    }
                    if (mouseClick) {
                        InputHelper.justClickedLeft = false;
                    }
                    if (CardCrawlGame.sound != null) {
                        CardCrawlGame.sound.play("UI_CLICK_1");
                    }
                    submitEndTurn();
                    btn.enabled = false;
                    etbIsDisabledField.setBoolean(btn, true);
                    btn.updateText("Waiting...");
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("EndTurnButton bridge failed", e);
        }
    }

    private boolean hasNoPlayableCards() {
        if (adapter == null) { return false; }
        String me = session.localPlayerId();
        String t = selectedEnemyId != null && adapter.enemyAlive(selectedEnemyId)
                ? selectedEnemyId : adapter.firstLivingEnemyId();
        for (String cid : adapter.handIds(me)) {
            String target = adapter.cardNeedsTarget(me, cid) ? t : "";
            if (adapter.canPlay(me, cid, target)) {
                return false;
            }
        }
        return true;
    }

    private static void ensureEndTurnButtonFields() throws NoSuchFieldException {
        if (etbHbField == null) {
            etbHbField = EndTurnButton.class.getDeclaredField("hb");
            etbHbField.setAccessible(true);
            etbCurrentXField = EndTurnButton.class.getDeclaredField("current_x");
            etbCurrentXField.setAccessible(true);
            etbCurrentYField = EndTurnButton.class.getDeclaredField("current_y");
            etbCurrentYField.setAccessible(true);
            etbTargetXField = EndTurnButton.class.getDeclaredField("target_x");
            etbTargetXField.setAccessible(true);
            etbIsHiddenField = EndTurnButton.class.getDeclaredField("isHidden");
            etbIsHiddenField.setAccessible(true);
            etbIsDisabledField = EndTurnButton.class.getDeclaredField("isDisabled");
            etbIsDisabledField.setAccessible(true);
        }
    }

    private void completeNativeCombat() {
        boolean won = adapter.won();
        RunRngSet postRng = adapter.exportRunRngSet();
        PlayerSyncSnapshot postLocal = adapter.exportPlayerSyncSnapshot(
                session.localPlayerId(), localPreCombatSnapshot);

        session.updateRunRng(postRng);
        VanillaRngBridge.applyRunRngToDungeon(postRng);
        VanillaRngBridge.applySnapshotToLocalPlayer(postLocal, AbstractDungeon.player);
        session.broadcastLocalHudStatus();

        // Clear shallow combat-panel pile mirrors cleanly
        if (AbstractDungeon.player != null) {
            AbstractDungeon.player.drawPile.clear();
            AbstractDungeon.player.discardPile.clear();
            AbstractDungeon.player.exhaustPile.clear();
            AbstractDungeon.player.hand.clear();
            AbstractDungeon.player.limbo.clear();
            AbstractDungeon.player.currentBlock = 0;
        }
        EnergyPanel.totalCount = 0;

        AbstractRoom room = activeRoom;
        phase = Phase.IDLE;
        activeRoom = null;
        nativeMonsters = null;
        adapter = null;
        driver = null;
        clearDragState();
        combatsCompleted++;

        if (won && room != null) {
            session.applyLocalPlayerRng();
            room.isBattleOver = true;
            room.phase = AbstractRoom.RoomPhase.COMPLETE;
            if (room.monsters != null && room.monsters.monsters != null) {
                room.monsters.monsters.clear();
            }
            if (AbstractDungeon.overlayMenu != null) {
                AbstractDungeon.overlayMenu.hideCombatPanels();
            }
            room.rewards.clear();
            int goldAmt;
            if (room instanceof MonsterRoomBoss) {
                goldAmt = AbstractDungeon.treasureRng.random(95, 105);
                if (AbstractDungeon.ascensionLevel >= 13) {
                    goldAmt = Math.round(goldAmt * 0.75f);
                }
            } else if (room instanceof MonsterRoomElite) {
                goldAmt = AbstractDungeon.treasureRng.random(25, 35);
            } else {
                goldAmt = AbstractDungeon.treasureRng.random(10, 20);
            }
            room.addGoldToRewards(goldAmt);
            room.addPotionToRewards();
            room.dropReward();
            session.captureLocalPlayerRng();
            boolean isAct1Or2Boss = (room instanceof MonsterRoomBoss)
                    && (Exordium.ID.equals(AbstractDungeon.id) || TheCity.ID.equals(AbstractDungeon.id));
            if (room instanceof MonsterRoomBoss && !isAct1Or2Boss) {
                if (AbstractDungeon.overlayMenu != null) {
                    AbstractDungeon.overlayMenu.proceedButton.show();
                }
            } else if (AbstractDungeon.combatRewardScreen != null) {
                AbstractDungeon.combatRewardScreen.open();
            }
        } else if (!won) {
            if (AbstractDungeon.overlayMenu != null) {
                AbstractDungeon.overlayMenu.hideCombatPanels();
            }
            AbstractDungeon.player.isDead = true;
            AbstractDungeon.deathScreen = new DeathScreen(null);
        }
    }

    private void ensureLivingTarget() {
        if (adapter != null && !adapter.enemyAlive(selectedEnemyId)) {
            selectedEnemyId = adapter.firstLivingEnemyId();
        }
    }

    private void clearDragState() {
        draggedCardId = null;
        dragMousePressed = false;
        dragMoved = false;
        hoveredEnemyId = null;
    }

    private void submitPlayCard(String cardId, String targetId) {
        String me = session.localPlayerId();
        String resolvedTarget = adapter.cardNeedsTarget(me, cardId) ? targetId : "";
        if (!adapter.canPlay(me, cardId, resolvedTarget)) {
            return;
        }
        clearDragState();
        if (CardCrawlGame.sound != null) {
            CardCrawlGame.sound.play("CARD_SELECT");
        }
        session.sendWire(RunWire.combatCommand(new Command(session.sessionId(), me, ++clientSeq, "PLAY_CARD",
                new CardPlayInput(cardId, resolvedTarget).encode())));
        unconfirmedSubmits++;
    }

    private void driveAutoPilot() {
        if (adapter.finished() || driver.activeAction() != 0) { return; }
        String me = session.localPlayerId();
        if (adapter.isOwnerSuspended(me)) {
            long actId = adapter.suspendedActionId(me);
            if (actId != 0L && submittedChoiceAction != actId) {
                long cid = adapter.suspendedChoiceId(me);
                byte[] payload = adapter.autoChoicePayload(me);
                session.sendWire(RunWire.combatChoice(new PlayerChoice(session.sessionId(), me, actId, cid, payload)));
                submittedChoiceAction = actId;
            }
            return;
        }
        if (adapter.ended(me) || unconfirmedSubmits > 0 || !myQueuedActions.isEmpty() || !adapter.actorIdle(me)) {
            return;
        }
        int myIdx = session.roster().indexOf(me);
        boolean otherReady = false;
        for (int i = 0; i < session.roster().size(); i++) {
            String pid = session.roster().get(i);
            if (i != myIdx && !adapter.ended(pid) && !adapter.isOwnerSuspended(pid)) {
                otherReady = true;
                break;
            }
        }
        if (otherReady && (committedCount % session.roster().size()) != myIdx) { return; }
        ensureLivingTarget();
        String target = selectedEnemyId;
        if (target == null || target.isEmpty()) { return; }
        if (adapter.round() <= autoPilotPassUntilRound) {
            session.sendWire(RunWire.combatCommand(new Command(session.sessionId(), me, ++clientSeq, "END_TURN", new byte[0])));
            unconfirmedSubmits++;
            return;
        }
        String playable = adapter.automaticPlayCard(me, target);
        if (playable != null) {
            String cardTarget = adapter.cardNeedsTarget(me, playable) ? target : "";
            session.sendWire(RunWire.combatCommand(new Command(session.sessionId(), me, ++clientSeq, "PLAY_CARD",
                    new CardPlayInput(playable, cardTarget).encode())));
            unconfirmedSubmits++;
            return;
        }
        session.sendWire(RunWire.combatCommand(new Command(session.sessionId(), me, ++clientSeq, "END_TURN", new byte[0])));
        unconfirmedSubmits++;
    }

    private void driveInteractiveInput() {
        if (adapter.finished() || Gdx.input == null || AbstractDungeon.isScreenUp) {
            clearDragState();
            return;
        }
        String me = session.localPlayerId();
        float mx = InputHelper.mX;
        float my = InputHelper.mY;
        hoveredEnemyId = adapter.hitTestEnemy(mx, my);

        if (Gdx.input.isKeyJustPressed(Input.Keys.TAB)) {
            List<String> ids = adapter.enemyIds();
            int start = Math.max(0, ids.indexOf(selectedEnemyId));
            for (int i = 1; i <= ids.size(); i++) {
                String cand = ids.get((start + i) % ids.size());
                if (adapter.enemyAlive(cand)) { selectedEnemyId = cand; break; }
            }
            return;
        }
        if (adapter.isOwnerSuspended(me)) {
            clearDragState();
            long actId = adapter.suspendedActionId(me);
            long cid = adapter.suspendedChoiceId(me);
            if (actId != 0L && cid != 0L && submittedChoiceAction != actId) {
                // Mouse click on choice card or Skip button
                if (InputHelper.justClickedLeft) {
                    String clickedOpt = adapter.hitTestChoiceOption(me, mx, my);
                    if (clickedOpt != null) {
                        InputHelper.justClickedLeft = false;
                        session.sendWire(RunWire.combatChoice(new PlayerChoice(
                                session.sessionId(), me, actId, cid, ResumableVanillaCombatAdapter.cardPayload(clickedOpt))));
                        submittedChoiceAction = actId;
                        return;
                    }
                    if (adapter.choiceCanPickZero(me)) {
                        float skipX = Settings.WIDTH * 0.50f;
                        float skipY = Settings.HEIGHT * 0.34f;
                        if (Math.abs(mx - skipX) <= 110f * Settings.scale && Math.abs(my - skipY) <= 28f * Settings.scale) {
                            InputHelper.justClickedLeft = false;
                            session.sendWire(RunWire.combatChoice(new PlayerChoice(
                                    session.sessionId(), me, actId, cid, ResumableVanillaCombatAdapter.cardPayload("NONE"))));
                            submittedChoiceAction = actId;
                            return;
                        }
                    }
                }
                List<String> opts = adapter.choiceOptionIds(me);
                int[] keys = {Input.Keys.NUM_1, Input.Keys.NUM_2, Input.Keys.NUM_3, Input.Keys.NUM_4, Input.Keys.NUM_5,
                        Input.Keys.NUM_6, Input.Keys.NUM_7, Input.Keys.NUM_8, Input.Keys.NUM_9, Input.Keys.NUM_0};
                for (int i = 0; i < opts.size() && i < keys.length; i++) {
                    if (Gdx.input.isKeyJustPressed(keys[i])) {
                        session.sendWire(RunWire.combatChoice(new PlayerChoice(
                                session.sessionId(), me, actId, cid, ResumableVanillaCombatAdapter.cardPayload(opts.get(i)))));
                        submittedChoiceAction = actId;
                        return;
                    }
                }
            }
            return;
        }
        if (adapter.ended(me) || unconfirmedSubmits > 0 || !myQueuedActions.isEmpty() || !adapter.actorIdle(me)) {
            clearDragState();
            return;
        }
        ensureLivingTarget();

        // Validate that currently dragged card is still in hand
        if (draggedCardId != null && !adapter.handIds(me).contains(draggedCardId)) {
            clearDragState();
        }

        // Right-click or ESC cancels active card drag / targeting
        if (draggedCardId != null && (InputHelper.justClickedRight || Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE))) {
            InputHelper.justClickedRight = false;
            clearDragState();
            return;
        }

        // Full mouse drag-and-drop + click-to-play handling
        if (draggedCardId == null) {
            if (InputHelper.justClickedLeft) {
                String clickedCard = adapter.hitTestHandCard(me, mx, my);
                if (clickedCard != null) {
                    String previewTarget = adapter.cardNeedsTarget(me, clickedCard) ? selectedEnemyId : "";
                    if (adapter.canPlay(me, clickedCard, previewTarget)) {
                        draggedCardId = clickedCard;
                        dragMousePressed = true;
                        dragMoved = false;
                        dragStartX = mx;
                        dragStartY = my;
                        InputHelper.justClickedLeft = false;
                        if (CardCrawlGame.sound != null) {
                            CardCrawlGame.sound.play("CARD_OBTAIN");
                        }
                        return;
                    }
                } else if (hoveredEnemyId != null && adapter.enemyAlive(hoveredEnemyId)) {
                    selectedEnemyId = hoveredEnemyId;
                    InputHelper.justClickedLeft = false;
                    return;
                }
            }
        } else {
            boolean needsTarget = adapter.cardNeedsTarget(me, draggedCardId);
            if (Math.hypot(mx - dragStartX, my - dragStartY) > 22f * Settings.scale) {
                dragMoved = true;
            }
            if (dragMousePressed) {
                if (!Gdx.input.isButtonPressed(Input.Buttons.LEFT)) {
                    // Mouse released after pressing on the card
                    dragMousePressed = false;
                    if (needsTarget) {
                        if (hoveredEnemyId != null && adapter.enemyAlive(hoveredEnemyId)) {
                            selectedEnemyId = hoveredEnemyId;
                            submitPlayCard(draggedCardId, hoveredEnemyId);
                            return;
                        }
                        if (dragMoved) {
                            // Dragged away from any enemy and released -> cancel back to hand
                            clearDragState();
                            return;
                        }
                        // Short click without dragging -> stay in click-to-target mode until next click!
                    } else {
                        if (my > Settings.HEIGHT * 0.28f) {
                            submitPlayCard(draggedCardId, "");
                            return;
                        }
                        if (dragMoved) {
                            // Dragged low and released -> cancel back to hand
                            clearDragState();
                            return;
                        }
                        // Short click without dragging -> stay in click-to-play mode until next click!
                    }
                }
            } else {
                // Click-selected mode: second click plays or cancels
                if (InputHelper.justClickedLeft) {
                    InputHelper.justClickedLeft = false;
                    if (needsTarget) {
                        if (hoveredEnemyId != null && adapter.enemyAlive(hoveredEnemyId)) {
                            selectedEnemyId = hoveredEnemyId;
                            submitPlayCard(draggedCardId, hoveredEnemyId);
                            return;
                        }
                        clearDragState();
                        return;
                    } else {
                        if (my > Settings.HEIGHT * 0.26f) {
                            submitPlayCard(draggedCardId, "");
                            return;
                        }
                        clearDragState();
                        return;
                    }
                }
            }
            return;
        }

        // Fast keyboard shortcuts remain fully supported alongside mouse play
        List<String> hand = adapter.handIds(me);
        int[] keys = {Input.Keys.NUM_1, Input.Keys.NUM_2, Input.Keys.NUM_3, Input.Keys.NUM_4, Input.Keys.NUM_5,
                Input.Keys.NUM_6, Input.Keys.NUM_7, Input.Keys.NUM_8, Input.Keys.NUM_9, Input.Keys.NUM_0};
        for (int i = 0; i < hand.size() && i < keys.length; i++) {
            if (Gdx.input.isKeyJustPressed(keys[i])) {
                String cid = hand.get(i);
                String t = adapter.cardNeedsTarget(me, cid) ? selectedEnemyId : "";
                if (adapter.canPlay(me, cid, t)) {
                    submitPlayCard(cid, t);
                }
                return;
            }
        }
        int[] pKeys = {Input.Keys.F1, Input.Keys.F2, Input.Keys.F3, Input.Keys.F4, Input.Keys.F5};
        for (int s = 0; s < Math.min(5, adapter.potionSlots(me)); s++) {
            if (Gdx.input.isKeyJustPressed(pKeys[s]) && adapter.canUsePotion(me, s)) {
                submitUsePotion(s, selectedEnemyId);
                return;
            }
        }
    }

    /** Pass 1 (inside AbstractRoom.render): renders characters, monsters, health bars, intents, and VFX. */
    void render(SpriteBatch sb) {
        if (phase == Phase.IDLE) { return; }
        ensurePixel();
        float w = Settings.WIDTH;
        float h = Settings.HEIGHT;
        if (phase == Phase.SYNCING) {
            sb.setColor(new Color(0.04f, 0.06f, 0.12f, 0.85f));
            sb.draw(pixel, w * 0.25f, h * 0.44f, w * 0.50f, h * 0.12f);
            sb.setColor(Color.WHITE);
            FontHelper.renderFontCentered(sb, FontHelper.tipBodyFont,
                    "CO-OP COMBAT SYNC (CombatStateSynchronizer) | Waiting for party...",
                    w * 0.50f, h * 0.50f, Color.GOLD);
            return;
        }
        if (adapter == null) { return; }
        adapter.renderBattleWorld(sb, session.localPlayerId(), selectedEnemyId, hoveredEnemyId);
    }

    /** Pass 2 (inside OverlayMenu.render postfix): renders hand cards, targeting arrow, and choices ABOVE scene foreground. */
    void renderOverlayHand(SpriteBatch sb) {
        if (phase != Phase.FIGHTING || adapter == null || AbstractDungeon.isScreenUp) { return; }
        ensurePixel();
        float w = Settings.WIDTH;
        float h = Settings.HEIGHT;
        String me = session.localPlayerId();
        boolean targetingEnemy = draggedCardId != null && adapter.cardNeedsTarget(me, draggedCardId);
        adapter.renderBattleHand(sb, me, selectedEnemyId, draggedCardId,
                InputHelper.mX, InputHelper.mY, targetingEnemy, hoveredEnemyId);

        if (targetingEnemy) {
            renderTargetingArrow(sb, w * 0.50f, h * 0.31f, InputHelper.mX, InputHelper.mY,
                    hoveredEnemyId != null && adapter.enemyAlive(hoveredEnemyId));
        }

        if (adapter.isOwnerSuspended(me)) {
            sb.setColor(new Color(0.02f, 0.03f, 0.07f, 0.72f));
            sb.draw(pixel, 0f, 0f, w, h);
            sb.setColor(Color.WHITE);
            FontHelper.renderFontCentered(sb, FontHelper.tipBodyFont,
                    "CHOOSE CARD (" + adapter.suspendedScreenKind(me) + ") — Click a card or press [1-9]",
                    w * 0.50f, h * 0.78f, Color.GOLD);
            adapter.renderChoiceOverlay(sb, me);
            if (adapter.choiceCanPickZero(me)) {
                float sx = w * 0.50f - 110f * Settings.scale;
                float sy = h * 0.34f - 26f * Settings.scale;
                sb.setColor(new Color(0.22f, 0.32f, 0.46f, 0.95f));
                sb.draw(pixel, sx, sy, 220f * Settings.scale, 52f * Settings.scale);
                sb.setColor(Color.WHITE);
                FontHelper.renderFontCentered(sb, FontHelper.tipBodyFont, "Skip / Confirm 0",
                        w * 0.50f, h * 0.34f, Color.WHITE);
            }
        }
    }

    private void renderTargetingArrow(SpriteBatch sb, float startX, float startY,
                                      float endX, float endY, boolean lockedOnEnemy) {
        if (ImageMaster.TARGET_UI_CIRCLE == null || ImageMaster.TARGET_UI_ARROW == null) {
            return;
        }
        arrowP0.set(startX, startY);
        arrowP2.set(endX, endY);
        arrowP1.set((startX + endX) * 0.5f, Math.max(startY, endY) + 180f * Settings.scale);

        Color tint = lockedOnEnemy ? new Color(1.0f, 0.25f, 0.25f, 0.95f) : new Color(1.0f, 0.88f, 0.35f, 0.92f);
        sb.setColor(tint);
        int dots = 18;
        for (int i = 1; i < dots; i++) {
            float t = i / (float) dots;
            Bezier.quadratic(arrowPoint, t, arrowP0, arrowP1, arrowP2, new Vector2());
            float scale = (0.45f + 0.45f * t) * Settings.scale;
            float size = 64f * scale;
            sb.draw(ImageMaster.TARGET_UI_CIRCLE, arrowPoint.x - size * 0.5f, arrowPoint.y - size * 0.5f, size, size);
        }
        float angleDeg = MathUtils.atan2(endY - arrowP1.y, endX - arrowP1.x) * MathUtils.radiansToDegrees - 90f;
        sb.draw(ImageMaster.TARGET_UI_ARROW,
                endX - 128f, endY - 128f, 128f, 128f, 256f, 256f,
                Settings.scale, Settings.scale, angleDeg,
                0, 0, 256, 256, false, false);
        sb.setColor(Color.WHITE);
    }

    private void ensurePixel() {
        if (pixel == null) {
            Pixmap pm = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
            pm.setColor(Color.WHITE);
            pm.fill();
            pixel = new Texture(pm);
            pm.dispose();
        }
    }
}
