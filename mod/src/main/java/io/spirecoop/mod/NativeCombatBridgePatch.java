package io.spirecoop.mod;

import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePostfixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.OverlayMenu;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.dungeons.Exordium;
import com.megacrit.cardcrawl.dungeons.TheBeyond;
import com.megacrit.cardcrawl.dungeons.TheCity;
import com.megacrit.cardcrawl.dungeons.TheEnding;
import com.megacrit.cardcrawl.events.AbstractEvent;
import com.megacrit.cardcrawl.events.AbstractImageEvent;
import com.megacrit.cardcrawl.events.GenericEventDialog;
import com.megacrit.cardcrawl.rewards.RewardItem;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.MonsterRoom;
import com.megacrit.cardcrawl.rooms.MonsterRoomBoss;
import com.megacrit.cardcrawl.rooms.MonsterRoomElite;
import com.megacrit.cardcrawl.ui.buttons.EndTurnButton;
import com.megacrit.cardcrawl.ui.panels.PotionPopUp;

/**
 * SpirePatches seamlessly bridging native STS1 combat rooms (including event combats),
 * multi-act shared {@code RunRngSet} map &amp; boss generation, native {@link EndTurnButton},
 * native {@link PotionPopUp}, reward HUD key broadcasts, and clean Main Menu teardown into
 * {@link NativeCombatBridge} / {@link NativeCoopSession}.
 */
public final class NativeCombatBridgePatch {
    private NativeCombatBridgePatch() { }

    @SpirePatch(clz = Settings.class, method = "setFinalActAvailability")
    public static final class AlwaysEnableAct4KeysInCoop {
        @SpirePostfixPatch
        public static void postfix() {
            if (NativeCoopSession.isActive()) {
                Settings.isFinalActAvailable = true;
            }
        }
    }

    // --- Shared RunRngSet sync across Acts 1-4 maps & Boss selection ---

    @SpirePatch(clz = AbstractDungeon.class, method = "generateMap")
    public static final class SyncRunRngAroundGenerateMap {
        @SpirePrefixPatch
        public static void prefix() {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null) {
                VanillaRngBridge.applyRunRngToDungeon(s.runRng());
            }
        }

        @SpirePostfixPatch
        public static void postfix() {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null) {
                s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng()));
            }
        }
    }

    @SpirePatch(clz = Exordium.class, method = "initializeBoss")
    public static final class SyncBossRngAct1 {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { VanillaRngBridge.applyRunRngToDungeon(s.runRng()); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng())); } }
    }

    @SpirePatch(clz = TheCity.class, method = "initializeBoss")
    public static final class SyncBossRngAct2 {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { VanillaRngBridge.applyRunRngToDungeon(s.runRng()); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng())); } }
    }

    @SpirePatch(clz = TheBeyond.class, method = "initializeBoss")
    public static final class SyncBossRngAct3 {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { VanillaRngBridge.applyRunRngToDungeon(s.runRng()); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng())); } }
    }

    @SpirePatch(clz = TheEnding.class, method = "initializeBoss")
    public static final class SyncBossRngAct4 {
        @SpirePrefixPatch public static void prefix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { VanillaRngBridge.applyRunRngToDungeon(s.runRng()); } }
        @SpirePostfixPatch public static void postfix() { NativeCoopSession s = NativeCoopSession.get(); if (s != null) { s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng())); } }
    }

    // --- Combat room entries: Monster / Elite / Boss / Event combats ---

    @SpirePatch(clz = MonsterRoom.class, method = "onPlayerEntry")
    public static final class InterceptMonsterRoomEntry {
        @SpirePrefixPatch
        public static void prefix(MonsterRoom __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && !(__instance instanceof MonsterRoomElite) && !(__instance instanceof MonsterRoomBoss)) {
                VanillaRngBridge.applyRunRngToDungeon(s.runRng());
            }
        }

        @SpirePostfixPatch
        public static void postfix(MonsterRoom __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && !(__instance instanceof MonsterRoomElite) && !(__instance instanceof MonsterRoomBoss)) {
                s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng()));
                s.onNativeCombatRoomEntered(__instance, false);
            }
        }
    }

    @SpirePatch(clz = MonsterRoomElite.class, method = "onPlayerEntry")
    public static final class InterceptEliteRoomEntry {
        @SpirePrefixPatch
        public static void prefix(MonsterRoomElite __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null) {
                VanillaRngBridge.applyRunRngToDungeon(s.runRng());
            }
        }

        @SpirePostfixPatch
        public static void postfix(MonsterRoomElite __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null) {
                s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng()));
                boolean burning = AbstractDungeon.currMapNode != null && AbstractDungeon.currMapNode.hasEmeraldKey;
                s.onNativeCombatRoomEntered(__instance, burning);
            }
        }
    }

    @SpirePatch(clz = MonsterRoomBoss.class, method = "onPlayerEntry")
    public static final class InterceptBossRoomEntry {
        @SpirePrefixPatch
        public static void prefix(MonsterRoomBoss __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null) {
                VanillaRngBridge.applyRunRngToDungeon(s.runRng());
            }
        }

        @SpirePostfixPatch
        public static void postfix(MonsterRoomBoss __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null) {
                s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng()));
                s.onNativeCombatRoomEntered(__instance, false);
            }
        }
    }

    @SpirePatch(clz = AbstractEvent.class, method = "enterCombat")
    public static final class InterceptEventCombat {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(AbstractEvent __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s == null || AbstractDungeon.getCurrRoom() == null) {
                return SpireReturn.Continue();
            }
            VanillaRngBridge.applyRunRngToDungeon(s.runRng());
            if (__instance.roomEventText != null) {
                __instance.roomEventText.clear();
                __instance.roomEventText.hide();
            }
            AbstractRoom room = AbstractDungeon.getCurrRoom();
            room.phase = AbstractRoom.RoomPhase.COMBAT;
            if (room.monsters != null) {
                room.monsters.init();
            }
            AbstractRoom.waitTimer = 10.0f;
            __instance.hasFocus = true;
            s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng()));
            s.onNativeCombatRoomEntered(room, false);
            return SpireReturn.Return(null);
        }
    }

    @SpirePatch(clz = AbstractImageEvent.class, method = "enterCombatFromImage")
    public static final class InterceptImageEventCombat {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(AbstractImageEvent __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s == null || AbstractDungeon.getCurrRoom() == null) {
                return SpireReturn.Continue();
            }
            VanillaRngBridge.applyRunRngToDungeon(s.runRng());
            AbstractRoom room = AbstractDungeon.getCurrRoom();
            room.smoked = false;
            if (AbstractDungeon.player != null) {
                AbstractDungeon.player.isEscaping = false;
            }
            room.phase = AbstractRoom.RoomPhase.COMBAT;
            if (room.monsters != null) {
                room.monsters.init();
            }
            AbstractRoom.waitTimer = 10.0f;
            __instance.hasFocus = true;
            GenericEventDialog.hide();
            CardCrawlGame.fadeIn(1.5f);
            AbstractDungeon.rs = AbstractDungeon.RenderScene.NORMAL;
            s.updateRunRng(VanillaRngBridge.captureRunRngFromDungeon(s.runRng()));
            s.onNativeCombatRoomEntered(room, false);
            return SpireReturn.Return(null);
        }
    }

    // --- Active combat loop, rendering, EndTurnButton, and TopPanel PotionPopUp ---

    @SpirePatch(clz = AbstractRoom.class, method = "update")
    public static final class DriveCoopCombatUpdate {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(AbstractRoom __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && s.combatBridge().isActive()) {
                s.combatBridge().tick();
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = AbstractRoom.class, method = "render", paramtypez = {SpriteBatch.class})
    public static final class RenderCoopCombatOverlay {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(AbstractRoom __instance, SpriteBatch sb) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && s.combatBridge().isActive()) {
                s.combatBridge().render(sb);
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = OverlayMenu.class, method = "render", paramtypez = {SpriteBatch.class})
    public static final class RenderCoopHandAboveForeground {
        @SpirePostfixPatch
        public static void postfix(OverlayMenu __instance, SpriteBatch sb) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && s.combatBridge().isActive() && !ResumableVanillaCombatAdapter.isActiveScope()) {
                s.combatBridge().renderOverlayHand(sb);
            }
        }
    }

    @SpirePatch(clz = EndTurnButton.class, method = "update")
    public static final class BridgeNativeEndTurnButton {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(EndTurnButton __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && s.combatBridge().isActive() && !ResumableVanillaCombatAdapter.isActiveScope()) {
                s.combatBridge().updateNativeEndTurnButton(__instance);
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = EndTurnButton.class, method = "disable", paramtypez = {boolean.class})
    public static final class GuardSinglePlayerEndTurn {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(EndTurnButton __instance, boolean isEnemyTurn) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && s.combatBridge().isActive() && !ResumableVanillaCombatAdapter.isActiveScope()) {
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = PotionPopUp.class, method = "updateInput")
    public static final class BridgePotionPopUpInput {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(PotionPopUp __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && s.combatBridge().isActive() && s.combatBridge().interceptNativePotionUse(__instance)) {
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = PotionPopUp.class, method = "updateTargetMode")
    public static final class BridgePotionPopUpTarget {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(PotionPopUp __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && s.combatBridge().isActive() && s.combatBridge().interceptNativePotionUse(__instance)) {
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    // --- Broadcast live HUD updates when claiming keys/relics/potions/gold ---

    @SpirePatch(clz = RewardItem.class, method = "claimReward")
    public static final class BroadcastHudOnRewardClaim {
        @SpirePostfixPatch
        public static void postfix(RewardItem __instance) {
            NativeCoopSession s = NativeCoopSession.get();
            if (s != null && !ResumableVanillaCombatAdapter.isActiveScope()) {
                s.broadcastLocalHudStatus();
            }
        }
    }

    // --- Clean session teardown when returning to Main Menu / Victory credits ---

    @SpirePatch(clz = CardCrawlGame.class, method = "startOver")
    public static final class StopCoopOnStartOver {
        @SpirePrefixPatch
        public static void prefix() {
            if (NativeCoopSession.isActive()) {
                NativeCoopSession.stop();
            }
        }
    }

    @SpirePatch(clz = CardCrawlGame.class, method = "startOverButShowCredits")
    public static final class StopCoopOnCredits {
        @SpirePrefixPatch
        public static void prefix() {
            if (NativeCoopSession.isActive()) {
                NativeCoopSession.stop();
            }
        }
    }
}
