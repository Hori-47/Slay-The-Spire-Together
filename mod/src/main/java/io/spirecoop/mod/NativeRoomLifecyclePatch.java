package io.spirecoop.mod;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePostfixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.dungeons.TheBeyond;
import com.megacrit.cardcrawl.dungeons.TheEnding;
import com.megacrit.cardcrawl.helpers.FontHelper;
import com.megacrit.cardcrawl.helpers.Hitbox;
import com.megacrit.cardcrawl.helpers.input.InputActionSet;
import com.megacrit.cardcrawl.helpers.input.InputHelper;
import com.megacrit.cardcrawl.neow.NeowRoom;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.EventRoom;
import com.megacrit.cardcrawl.rooms.MonsterRoomBoss;
import com.megacrit.cardcrawl.rooms.RestRoom;
import com.megacrit.cardcrawl.rooms.ShopRoom;
import com.megacrit.cardcrawl.rooms.TreasureRoom;
import com.megacrit.cardcrawl.rooms.TreasureRoomBoss;
import com.megacrit.cardcrawl.saveAndContinue.SaveFile;
import com.megacrit.cardcrawl.screens.CombatRewardScreen;
import com.megacrit.cardcrawl.ui.buttons.ProceedButton;
import com.megacrit.cardcrawl.ui.panels.TopPanel;
import io.spirecoop.core.PlayerSyncSnapshot;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Stage 4 SpirePatches integrating STS1's native out-of-combat screens with STS2's architecture:
 * <ul>
 *   <li>Binds each player's independent {@code PlayerRngSet} before/after native Shop, Campfire,
 *       Treasure, Boss Treasure, Event, Neow, and CombatReward screens</li>
 *   <li>Synchronizes native {@link ProceedButton} via an all-players Ready barrier so teammates
 *       finish shopping/smithing/looting at their own pace and advance together</li>
 *   <li>Renders a compact native TopPanel teammate status + Act 4 3-key indicator strip</li>
 * </ul>
 */
public final class NativeRoomLifecyclePatch {
    private static Field proceedHiddenField;
    private static Field proceedHbField;

    private NativeRoomLifecyclePatch() { }

    private static boolean isProceedHidden(ProceedButton btn) {
        try {
            if (proceedHiddenField == null) {
                proceedHiddenField = ProceedButton.class.getDeclaredField("isHidden");
                proceedHiddenField.setAccessible(true);
            }
            return proceedHiddenField.getBoolean(btn);
        } catch (ReflectiveOperationException e) {
            return true;
        }
    }

    private static Hitbox proceedHb(ProceedButton btn) {
        try {
            if (proceedHbField == null) {
                proceedHbField = ProceedButton.class.getDeclaredField("hb");
                proceedHbField.setAccessible(true);
            }
            return (Hitbox) proceedHbField.get(btn);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static boolean isNonCombatRoom(AbstractRoom room) {
        return room instanceof ShopRoom
                || room instanceof RestRoom
                || room instanceof TreasureRoom
                || room instanceof TreasureRoomBoss
                || room instanceof EventRoom
                || room instanceof NeowRoom;
    }

    // --- 1. Maintain independent per-player PlayerRngSet across floor transitions and native outer rooms ---

    @SpirePatch(clz = AbstractDungeon.class, method = "nextRoomTransition", paramtypez = {SaveFile.class})
    public static final class PreservePlayerRngAcrossTransition {
        @SpirePrefixPatch
        public static void prefix(AbstractDungeon __instance, SaveFile saveFile) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && AbstractDungeon.currMapNode != null && isNonCombatRoom(AbstractDungeon.getCurrRoom())) {
                s.captureLocalPlayerRng();
            }
        }

        @SpirePostfixPatch
        public static void postfix(AbstractDungeon __instance, SaveFile saveFile) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && AbstractDungeon.currMapNode != null && isNonCombatRoom(AbstractDungeon.getCurrRoom())) {
                s.captureLocalPlayerRng();
                s.broadcastLocalHudStatus();
            }
        }
    }

    @SpirePatch(clz = ShopRoom.class, method = "onPlayerEntry")
    public static final class BindPlayerRngShop {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.applyLocalPlayerRng(); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.captureLocalPlayerRng(); } }
    }

    @SpirePatch(clz = TreasureRoom.class, method = "onPlayerEntry")
    public static final class BindPlayerRngTreasure {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.applyLocalPlayerRng(); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.captureLocalPlayerRng(); } }
    }

    @SpirePatch(clz = TreasureRoomBoss.class, method = "onPlayerEntry")
    public static final class BindPlayerRngBossTreasure {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.applyLocalPlayerRng(); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.captureLocalPlayerRng(); } }
    }

    @SpirePatch(clz = EventRoom.class, method = "onPlayerEntry")
    public static final class BindPlayerRngEvent {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.applyLocalPlayerRng(); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.captureLocalPlayerRng(); } }
    }

    @SpirePatch(clz = RestRoom.class, method = "onPlayerEntry")
    public static final class BindPlayerRngRest {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.applyLocalPlayerRng(); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.captureLocalPlayerRng(); } }
    }

    @SpirePatch(clz = NeowRoom.class, method = "onPlayerEntry")
    public static final class BindPlayerRngNeow {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.applyLocalPlayerRng(); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.captureLocalPlayerRng(); } }
    }

    @SpirePatch(clz = CombatRewardScreen.class, method = "setupItemReward")
    public static final class BindPlayerRngCombatReward {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.applyLocalPlayerRng(); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.captureLocalPlayerRng(); } }
    }

    // --- 2. All-Players ProceedButton Ready Barrier ---

    @SpirePatch(clz = ProceedButton.class, method = "update")
    public static final class SynchronizeProceedButton {
        private static void invokeProceedMethod(ProceedButton btn, String name, Class<?>[] types, Object... args) {
            try {
                Method m = ProceedButton.class.getDeclaredMethod(name, types);
                m.setAccessible(true);
                m.invoke(btn, args);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to invoke ProceedButton." + name, e);
            }
        }

        private static void executeSynchronizedProceed(ProceedButton btn, NativeCoopSession session) {
            session.beginProceedRelease();
            try {
                btn.setLabel(ProceedButton.LABEL[0]);
                AbstractRoom curr = AbstractDungeon.currMapNode == null ? null : AbstractDungeon.getCurrRoom();
                if (curr instanceof MonsterRoomBoss) {
                    if (TheBeyond.ID.equals(AbstractDungeon.id)) {
                        if (AbstractDungeon.ascensionLevel >= 20 && AbstractDungeon.bossList.size() == 2) {
                            invokeProceedMethod(btn, "goToDoubleBoss", new Class<?>[0]);
                        } else {
                            // Act 4 all-players 3-key gate: ONLY allow TheDoor/TheEnding if EVERY player holds R+S+E!
                            boolean origFinal = Settings.isFinalActAvailable;
                            boolean origR = Settings.hasRubyKey, origS = Settings.hasSapphireKey, origE = Settings.hasEmeraldKey;
                            boolean teamUnlocked = session.allPlayersHaveAllKeys();
                            if (!teamUnlocked) {
                                Settings.hasRubyKey = false;
                                Settings.hasSapphireKey = false;
                                Settings.hasEmeraldKey = false;
                            }
                            try {
                                invokeProceedMethod(btn, "goToVictoryRoomOrTheDoor", new Class<?>[0]);
                            } finally {
                                Settings.isFinalActAvailable = origFinal;
                                Settings.hasRubyKey = origR;
                                Settings.hasSapphireKey = origS;
                                Settings.hasEmeraldKey = origE;
                            }
                        }
                    } else if (TheEnding.ID.equals(AbstractDungeon.id)) {
                        invokeProceedMethod(btn, "goToTrueVictoryRoom", new Class<?>[0]);
                    } else {
                        invokeProceedMethod(btn, "goToTreasureRoom", new Class<?>[0]);
                    }
                } else if (curr instanceof TreasureRoomBoss) {
                    invokeProceedMethod(btn, "goToNextDungeon", new Class<?>[]{AbstractRoom.class}, curr);
                } else {
                    AbstractDungeon.closeCurrentScreen();
                    if (AbstractDungeon.dungeonMapScreen != null) {
                        AbstractDungeon.dungeonMapScreen.open(false);
                    }
                }
                btn.hide();
            } finally {
                session.endProceedRelease();
            }
        }

        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(ProceedButton __instance) {
            NativeCoopSession session = NativeCoopSession.get();
            if (session == null || session.isReleasingProceed() || isProceedHidden(__instance)) {
                return SpireReturn.Continue();
            }
            Hitbox hb = proceedHb(__instance);
            if (hb == null) {
                return SpireReturn.Continue();
            }
            // If everyone is ready, execute the synchronized native Proceed action immediately!
            if (session.isLocalProceedReady() && session.allPlayersRoomReady()) {
                executeSynchronizedProceed(__instance, session);
                return SpireReturn.Return(null);
            }
            // Update waiting counter label while local player is waiting for teammates
            if (session.isLocalProceedReady()) {
                __instance.setLabel("Wait (" + session.roomReadyCount() + "/" + session.roster().size() + ")");
            }
            boolean keyPressed = InputActionSet.proceed != null && InputActionSet.proceed.isJustPressed();
            boolean clicked = hb.clicked || (hb.hovered && InputHelper.justClickedLeft) || keyPressed;
            if (clicked) {
                hb.clicked = false;
                InputHelper.justClickedLeft = false;
                session.toggleLocalProceedReady();
                if (session.isLocalProceedReady()) {
                    if (session.allPlayersRoomReady()) {
                        executeSynchronizedProceed(__instance, session);
                        return SpireReturn.Return(null);
                    }
                    __instance.setLabel("Wait (" + session.roomReadyCount() + "/" + session.roster().size() + ")");
                } else {
                    __instance.setLabel(ProceedButton.LABEL[0]);
                }
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    // --- 3. Compact Native TopPanel Teammate Status & Act 4 Key Strip ---

    @SpirePatch(clz = TopPanel.class, method = "render", paramtypez = {SpriteBatch.class})
    public static final class RenderNativeTeamHud {
        @SpirePostfixPatch
        public static void postfix(TopPanel __instance, SpriteBatch sb) {
            NativeCoopSession session = NativeCoopSession.get();
            if (session == null || AbstractDungeon.player == null) {
                return;
            }
            // Place cleanly below top bar; avoid overlapping ShopScreen's top-left card
            float x = 18.0f * Settings.scale;
            float y = AbstractDungeon.screen == AbstractDungeon.CurrentScreen.SHOP
                    ? (Settings.HEIGHT - 74.0f * Settings.scale)
                    : (Settings.HEIGHT - 155.0f * Settings.scale);
            String act4Tag = session.allPlayersHaveAllKeys()
                    ? "CO-OP | Act 4: UNLOCKED (All 3 Keys)"
                    : "CO-OP | Act 4: Need ALL R+S+E";
            FontHelper.renderFontLeftTopAligned(sb, FontHelper.tipBodyFont, act4Tag, x, y,
                    session.allPlayersHaveAllKeys() ? Color.LIME : Color.GOLD);
            if (AbstractDungeon.screen == AbstractDungeon.CurrentScreen.SHOP) {
                return;
            }
            y -= 24.0f * Settings.scale;
            ResumableVanillaCombatAdapter liveCombat = session.combatBridge().liveAdapter();
            for (String pid : session.roster()) {
                PlayerSyncSnapshot snap = session.partySnapshots().get(pid);
                boolean isLocal = pid.equals(session.localPlayerId());
                String readyTag = session.isPlayerRoomReady(pid) ? " [READY]" : "";
                String line;
                if (liveCombat != null && liveCombat.hasPlayer(pid)) {
                    String blk = liveCombat.block(pid) > 0 ? (" +" + liveCombat.block(pid) + "B") : "";
                    String stateTag = liveCombat.isOwnerSuspended(pid) ? " [CHOOSING]"
                            : (liveCombat.ended(pid) ? " [ENDED]" : "");
                    line = pid + (isLocal ? "*" : "") + " " + shortClass(liveCombat.playerClassName(pid))
                            + " " + liveCombat.health(pid) + "/" + liveCombat.maxHealth(pid) + "HP" + blk
                            + " E:" + liveCombat.energy(pid) + "/" + liveCombat.energyMaster(pid)
                            + stateTag;
                } else if (snap != null) {
                    String keys = (snap.hasRubyKey() ? "R" : "-")
                            + (snap.hasSapphireKey() ? "S" : "-")
                            + (snap.hasEmeraldKey() ? "E" : "-");
                    line = pid + (isLocal ? "*" : "") + " " + shortClass(snap.characterClass())
                            + " " + snap.currentHp() + "/" + snap.maxHp() + "HP " + snap.gold() + "g"
                            + " [" + keys + "]" + readyTag;
                } else {
                    line = pid + (isLocal ? "*" : "") + " (syncing...)" + readyTag;
                }
                FontHelper.renderFontLeftTopAligned(sb, FontHelper.tipBodyFont, line, x, y,
                        isLocal ? new Color(0.65f, 0.98f, 0.72f, 1.0f) : Color.WHITE);
                y -= 22.0f * Settings.scale;
            }
            if (liveCombat != null) {
                java.util.List<String> feed = session.combatBridge().recentCombatLog();
                if (!feed.isEmpty()) {
                    y -= 6.0f * Settings.scale;
                    for (String ev : feed) {
                        FontHelper.renderFontLeftTopAligned(sb, FontHelper.tipBodyFont, "> " + ev, x, y,
                                new Color(0.86f, 0.90f, 0.98f, 0.85f));
                        y -= 20.0f * Settings.scale;
                    }
                }
            }
        }

        private static String shortClass(String cls) {
            if ("IRONCLAD".equals(cls)) { return "IC"; }
            if ("THE_SILENT".equals(cls)) { return "SI"; }
            if ("DEFECT".equals(cls)) { return "DF"; }
            if ("WATCHER".equals(cls)) { return "WA"; }
            return cls;
        }
    }
}
