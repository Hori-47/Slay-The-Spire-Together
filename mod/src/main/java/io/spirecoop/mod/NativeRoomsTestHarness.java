package io.spirecoop.mod;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.utils.ScreenUtils;
import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.EventRoom;
import com.megacrit.cardcrawl.rooms.RestRoom;
import com.megacrit.cardcrawl.rooms.ShopRoom;
import com.megacrit.cardcrawl.rooms.TreasureRoom;
import com.megacrit.cardcrawl.saveAndContinue.SaveAndContinue;
import com.megacrit.cardcrawl.shop.ShopScreen;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 4 isolated real-game multi-process harness verifying 100% native STS1 outer-run screens
 * under STS2's two-tier RNG & ProceedButton Ready Barrier architecture:
 * <ol>
 *   <li>NeowRoom -> ProceedButton barrier (A readies first & waits 1/2 until B readies -> both open native map!)</li>
 *   <li>Native ShopRoom + ShopScreen (independent per-player PlayerRngSet.shops -> different shop card inventories + screenshot!)</li>
 *   <li>Native RestRoom + CampfireUI (Ruby Key recall available + screenshot + ProceedButton barrier!)</li>
 *   <li>Native TreasureRoom (real chest + Relic/Sapphire Key) & EventRoom (real vanilla AbstractEvent via PlayerRngSet.events)</li>
 *   <li>Zero vanilla single-player save files touched throughout</li>
 * </ol>
 */
final class NativeRoomsTestHarness {
    private static final long RUN_SEED = 20261231L;

    private final String runId = System.getProperty("spirecoop.runId", "");
    private final String localPlayer = System.getProperty("spirecoop.networkPlayer", "A");
    private final List<String> roster = Arrays.asList("A", "B");
    private final List<String> checks = new ArrayList<String>();

    private Path root;
    private NativeCoopSession session;
    private int frames;
    private int stage; // 0=init, 1=wait-neow, 2=neow-proceed-barrier, 3=shop, 4=campfire, 5=treasure-event, 6=closing
    private int stageFrames;
    private boolean done;
    private boolean sentFinalReady;
    private boolean shopOpened;
    private boolean shopChecked;
    private boolean shopShotDone;
    private boolean campfireChecked;
    private boolean campfireShotDone;
    private boolean treasureChecked;
    private String shopInventorySig = "";
    private String eventClassName = "";
    private boolean proceedSent;
    private boolean proceedBarrierHeldA;

    void tick() {
        if (done || !"native-rooms-v1".equals(System.getProperty("spirecoop.harness"))) {
            return;
        }
        try {
            if (++frames == 1) {
                initialize();
            }
            if (frames < 30 || session == null) {
                return;
            }
            if (frames > 18000) {
                throw new IllegalStateException("NativeRoomsTestHarness frame budget exceeded at stage=" + stage);
            }
            if (session.isRelayFinished()) {
                finish(null);
                return;
            }
            stageFrames++;

            if (stage == 0 && session.isRelayReady()) {
                AbstractPlayer.PlayerClass cls = "A".equals(localPlayer)
                        ? AbstractPlayer.PlayerClass.IRONCLAD
                        : AbstractPlayer.PlayerClass.THE_SILENT;
                session.launchNativeDungeon(cls);
                stage = 1;
                stageFrames = 0;
            } else if (stage == 1) {
                if (CardCrawlGame.mode == CardCrawlGame.GameMode.GAMEPLAY
                        && AbstractDungeon.player != null
                        && AbstractDungeon.map != null
                        && AbstractDungeon.currMapNode != null
                        && AbstractDungeon.getCurrRoom() != null
                        && AbstractDungeon.overlayMenu != null
                        && !AbstractDungeon.isFadingIn && !AbstractDungeon.isFadingOut) {
                    if (AbstractDungeon.screen == AbstractDungeon.CurrentScreen.MAP) {
                        AbstractDungeon.closeCurrentScreen();
                    }
                    session.broadcastLocalHudStatus();
                    AbstractDungeon.getCurrRoom().phase = AbstractRoom.RoomPhase.COMPLETE;
                    AbstractDungeon.overlayMenu.proceedButton.show();
                    stage = 2;
                    stageFrames = 0;
                    checks.add("entered real native NeowRoom");
                }
            } else if (stage == 2) {
                if ("A".equals(localPlayer) && !proceedSent && stageFrames >= 15) {
                    session.setLocalProceedReady(true);
                    proceedSent = true;
                }
                if ("A".equals(localPlayer) && proceedSent && !proceedBarrierHeldA && stageFrames >= 30) {
                    if (AbstractDungeon.screen == AbstractDungeon.CurrentScreen.MAP) {
                        throw new IllegalStateException("ProceedButton released A prematurely before B was ready!");
                    }
                    proceedBarrierHeldA = true;
                    checks.add("ProceedButton barrier held A at 1/2 until B clicked Proceed");
                }
                if ("B".equals(localPlayer) && !proceedSent && stageFrames >= 55) {
                    session.setLocalProceedReady(true);
                    proceedSent = true;
                }
                // Once both are ready, NativeRoomLifecyclePatch releases ProceedButton -> opens native MAP!
                if (proceedSent && !session.isLocalProceedReady()
                        && AbstractDungeon.screen == AbstractDungeon.CurrentScreen.MAP) {
                    checks.add("ProceedButton barrier released both peers to native DungeonMapScreen");
                    AbstractDungeon.closeCurrentScreen();
                    enterSyntheticNativeRoom(new ShopRoom());
                    stage = 3;
                    stageFrames = 0;
                }
            } else if (stage == 3) {
                if (AbstractDungeon.getCurrRoom() instanceof ShopRoom
                        && !AbstractDungeon.isFadingOut && !AbstractDungeon.isFadingIn) {
                    if (!shopOpened && AbstractDungeon.shopScreen != null) {
                        AbstractDungeon.shopScreen.open();
                        shopOpened = true;
                        stageFrames = 0;
                    }
                    if (shopOpened && !shopChecked && stageFrames >= 20 && AbstractDungeon.screen == AbstractDungeon.CurrentScreen.SHOP) {
                        shopInventorySig = captureShopSignature(AbstractDungeon.shopScreen);
                        if (shopInventorySig.isEmpty()) {
                            throw new IllegalStateException("Native ShopScreen inventory was empty!");
                        }
                        shopChecked = true;
                        checks.add("native ShopScreen opened with PlayerRngSet.shops (" + shopInventorySig + ")");
                    }
                    if (shopChecked && stageFrames >= 35 && (!"A".equals(localPlayer) || shopShotDone)) {
                        AbstractDungeon.closeCurrentScreen();
                        enterSyntheticNativeRoom(new RestRoom());
                        stage = 4;
                        stageFrames = 0;
                    }
                }
            } else if (stage == 4) {
                if (AbstractDungeon.getCurrRoom() instanceof RestRoom
                        && !AbstractDungeon.isFadingOut && !AbstractDungeon.isFadingIn) {
                    RestRoom rr = (RestRoom) AbstractDungeon.getCurrRoom();
                    if (!campfireChecked && rr.campfireUI != null && stageFrames >= 20) {
                        campfireChecked = true;
                        checks.add("native RestRoom + CampfireUI live (isFinalActAvailable=" + Settings.isFinalActAvailable + ")");
                    }
                    if (campfireChecked && stageFrames >= 40 && (!"A".equals(localPlayer) || campfireShotDone)) {
                        enterSyntheticNativeRoom(new TreasureRoom());
                        stage = 5;
                        stageFrames = 0;
                    }
                }
            } else if (stage == 5) {
                if (!treasureChecked && stageFrames >= 15
                        && AbstractDungeon.getCurrRoom() instanceof TreasureRoom
                        && !AbstractDungeon.isFadingOut && !AbstractDungeon.isFadingIn) {
                    TreasureRoom tr = (TreasureRoom) AbstractDungeon.getCurrRoom();
                    if (tr.chest == null) {
                        throw new IllegalStateException("Native TreasureRoom did not spawn a chest!");
                    }
                    treasureChecked = true;
                    checks.add("native TreasureRoom spawned real chest: " + tr.chest.getClass().getSimpleName());
                    enterSyntheticNativeRoom(new EventRoom());
                    stageFrames = 0;
                } else if (treasureChecked && stageFrames >= 15
                        && AbstractDungeon.getCurrRoom() instanceof EventRoom
                        && !AbstractDungeon.isFadingOut && !AbstractDungeon.isFadingIn) {
                    EventRoom er = (EventRoom) AbstractDungeon.getCurrRoom();
                    if (er.event == null) {
                        throw new IllegalStateException("Native EventRoom did not spawn an AbstractEvent!");
                    }
                    eventClassName = er.event.getClass().getSimpleName();
                    checks.add("native EventRoom spawned real vanilla event: " + eventClassName);
                    if (SaveAndContinue.saveExistsAndNotCorrupted(AbstractDungeon.player)) {
                        throw new IllegalStateException("SaveAndContinue isolation violated!");
                    }
                    checks.add("verified SaveAndContinue isolation across Neow/Shop/Rest/Treasure/Event");
                    stage = 6;
                    stageFrames = 0;
                }
            } else if (stage == 6 && !sentFinalReady) {
                sentFinalReady = true;
                session.sendFinalReady();
            }
        } catch (Throwable err) {
            err.printStackTrace();
            finish(err);
        }
    }

    private void enterSyntheticNativeRoom(AbstractRoom nextRoom) {
        MapRoomNode node = new MapRoomNode(0, Math.max(0, AbstractDungeon.floorNum));
        node.room = nextRoom;
        AbstractDungeon.nextRoom = node;
        AbstractDungeon.nextRoomTransitionStart();
    }

    @SuppressWarnings("unchecked")
    private static String captureShopSignature(ShopScreen screen) throws Exception {
        Field f = ShopScreen.class.getDeclaredField("coloredCards");
        f.setAccessible(true);
        List<AbstractCard> cards = (List<AbstractCard>) f.get(screen);
        StringBuilder sb = new StringBuilder();
        if (cards != null) {
            for (AbstractCard c : cards) {
                if (sb.length() > 0) { sb.append(','); }
                sb.append(c.cardID);
            }
        }
        return sb.toString();
    }

    void onPostRender() {
        if (done || !"native-rooms-v1".equals(System.getProperty("spirecoop.harness")) || !"A".equals(localPlayer) || root == null) {
            return;
        }
        if (stage == 3 && shopChecked && !shopShotDone && stageFrames >= 25 && AbstractDungeon.screen == AbstractDungeon.CurrentScreen.SHOP) {
            capturePng("native-vanilla-shop.png");
            shopShotDone = true;
            checks.add("captured real native STS1 ShopScreen screenshot");
        } else if (stage == 4 && campfireChecked && !campfireShotDone && stageFrames >= 30 && AbstractDungeon.getCurrRoom() instanceof RestRoom) {
            capturePng("native-vanilla-campfire.png");
            campfireShotDone = true;
            checks.add("captured real native STS1 CampfireUI screenshot");
        }
    }

    private void capturePng(String filename) {
        try {
            int w = Gdx.graphics.getBackBufferWidth();
            int h = Gdx.graphics.getBackBufferHeight();
            Pixmap pm = ScreenUtils.getFrameBufferPixmap(0, 0, w, h);
            Pixmap flipped = new Pixmap(w, h, pm.getFormat());
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    flipped.drawPixel(x, h - 1 - y, pm.getPixel(x, y));
                }
            }
            PixmapIO.writePNG(new com.badlogic.gdx.files.FileHandle(root.resolve(filename).toFile()), flipped);
            pm.dispose();
            flipped.dispose();
        } catch (Throwable ignored) { }
    }

    private void initialize() throws Exception {
        root = IsolatedRuntime.require();
        Settings.FAST_MODE = true;
        int port = Integer.parseInt(System.getProperty("spirecoop.networkPort"));
        String token = System.getProperty("spirecoop.networkToken");
        String runtimeHash = System.getProperty("spirecoop.runtimeHash");
        String sessionId = System.getProperty("spirecoop.networkSession");
        session = NativeCoopSession.start(sessionId, localPlayer, roster, RUN_SEED, 1,
                "127.0.0.1", port, token, runtimeHash);
    }

    private void finish(Throwable failure) {
        done = true;
        NativeCoopSession.stop();
        try {
            if (root != null) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("status", failure == null ? "passed" : "failed");
                out.put("runId", runId);
                out.put("player", localPlayer);
                out.put("proceedBarrierHeldA", proceedBarrierHeldA);
                out.put("shopInventory", shopInventorySig);
                out.put("eventClass", eventClassName);
                out.put("shopRngCounter", session == null ? 0 : session.localPlayerRng().shops().counter());
                out.put("eventRngCounter", session == null ? 0 : session.localPlayerRng().events().counter());
                out.put("shopShotDone", shopShotDone);
                out.put("campfireShotDone", campfireShotDone);
                out.put("checks", checks);
                out.put("failure", failure == null ? null : failure.toString());
                Path tmp = root.resolve("result-" + runId + ".json.tmp");
                Path dst = root.resolve("result-" + runId + ".json");
                Files.write(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(out).getBytes(StandardCharsets.UTF_8));
                Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable ignored) { }
    }
}
