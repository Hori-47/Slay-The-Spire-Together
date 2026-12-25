package io.spirecoop.mod;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePostfixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.FontHelper;
import com.megacrit.cardcrawl.helpers.controller.CInputActionSet;
import com.megacrit.cardcrawl.helpers.input.InputHelper;
import com.megacrit.cardcrawl.map.DungeonMap;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.rooms.AbstractRoom;

/**
 * SpirePatches adapting STS1's native {@link AbstractDungeon#generateSeeds()},
 * {@link MapRoomNode}, and {@link DungeonMap} for STS2-style cooperative map voting
 * and two-tier RNG binding — rendering 100% vanilla STS1 map art with teammate vote badges.
 */
public final class NativeMapSyncPatch {
    private NativeMapSyncPatch() { }

    @SpirePatch(clz = AbstractDungeon.class, method = "generateSeeds")
    public static final class BindTwoTierRngOnSeedGen {
        @SpirePostfixPatch
        public static void postfix() {
            NativeCoopSession.onAfterGenerateSeeds();
        }
    }

    @SpirePatch(clz = MapRoomNode.class, method = "update")
    public static final class InterceptMapNodeClick {
        @SpirePrefixPatch
        public static void prefix(MapRoomNode __instance) {
            NativeCoopSession session = NativeCoopSession.get();
            if (session == null || NativeCoopSession.isApplyingMapCommit()) {
                return;
            }
            if (AbstractDungeon.getCurrRoom() == null
                    || AbstractDungeon.getCurrRoom().phase != AbstractRoom.RoomPhase.COMPLETE
                    || AbstractDungeon.dungeonMapScreen == null
                    || AbstractDungeon.dungeonMapScreen.clicked) {
                return;
            }
            boolean clicked = __instance.hb != null && __instance.hb.hovered
                    && (InputHelper.justClickedLeft || (Settings.isControllerMode && CInputActionSet.select.isJustPressed()));
            if (!clicked) {
                return;
            }
            boolean reachable;
            if (!AbstractDungeon.firstRoomChosen) {
                reachable = __instance.y == 0 && __instance.hasEdges();
            } else {
                MapRoomNode curr = AbstractDungeon.getCurrMapNode();
                reachable = curr != null && (curr.isConnectedTo(__instance) || curr.wingedIsConnectedTo(__instance));
            }
            if (reachable) {
                InputHelper.justClickedLeft = false;
                session.submitMapVote(__instance.x, __instance.y, false);
            }
        }
    }

    @SpirePatch(clz = MapRoomNode.class, method = "render", paramtypez = {SpriteBatch.class})
    public static final class RenderMapNodeVoteBadge {
        @SpirePostfixPatch
        public static void postfix(MapRoomNode __instance, SpriteBatch sb) {
            NativeCoopSession session = NativeCoopSession.get();
            if (session == null || __instance.hb == null) {
                return;
            }
            String label = session.voteLabelForNode(__instance.x, __instance.y);
            if (!label.isEmpty()) {
                FontHelper.renderFontCentered(sb, FontHelper.tipBodyFont, label,
                        __instance.hb.cX, __instance.hb.cY + 34.0f * Settings.scale, Color.GOLD);
            }
        }
    }

    @SpirePatch(clz = DungeonMap.class, method = "update")
    public static final class InterceptBossIconClick {
        @SpirePrefixPatch
        public static void prefix(DungeonMap __instance) {
            NativeCoopSession session = NativeCoopSession.get();
            if (session == null || NativeCoopSession.isApplyingMapCommit()) {
                return;
            }
            if (!__instance.atBoss || __instance.bossHb == null || !__instance.bossHb.hovered) {
                return;
            }
            if (AbstractDungeon.getCurrRoom() == null
                    || AbstractDungeon.getCurrRoom().phase != AbstractRoom.RoomPhase.COMPLETE) {
                return;
            }
            if (InputHelper.justClickedLeft || (Settings.isControllerMode && CInputActionSet.select.isJustPressed())) {
                InputHelper.justClickedLeft = false;
                session.submitMapVote(-1, -1, true);
            }
        }
    }

    @SpirePatch(clz = DungeonMap.class, method = "renderBossIcon", paramtypez = {SpriteBatch.class})
    public static final class RenderBossVoteBadge {
        @SpirePostfixPatch
        public static void postfix(DungeonMap __instance, SpriteBatch sb) {
            NativeCoopSession session = NativeCoopSession.get();
            if (session == null || __instance.bossHb == null) {
                return;
            }
            String label = session.voteLabelForBoss();
            if (!label.isEmpty()) {
                FontHelper.renderFontCentered(sb, FontHelper.tipBodyFont, label,
                        __instance.bossHb.cX, __instance.bossHb.cY + 60.0f * Settings.scale, Color.GOLD);
            }
        }
    }
}
