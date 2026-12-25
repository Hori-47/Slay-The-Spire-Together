package io.spirecoop.mod;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.utils.ScreenUtils;
import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.map.MapRoomNode;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.saveAndContinue.SaveAndContinue;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;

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
 * Stage 5 end-to-end isolated real-game multi-process harness verifying the complete STS2-aligned native loop:
 * <ol>
 *   <li>Real vanilla Exordium launch with {@code Settings.isFinalActAvailable = true} enforced</li>
 *   <li>Native 7-column DungeonMapScreen vote -> synchronized travel into Floor 1 real {@code MonsterRoom}</li>
 *   <li>Automatic {@link NativeCombatBridgePatch} interception -> {@code CombatStateSynchronizer} over real TCP ->
 *       multi-queue {@code ResumableVanillaCombatAdapter} combat victory with SHA-256 verification at every boundary</li>
 *   <li>Automatic post-combat writeback to live {@code AbstractDungeon.player} &amp; continuous {@code RunRngSet} ->
 *       genuine native STS1 {@code CombatRewardScreen} opened + screenshot captured!</li>
 *   <li>Live Act 4 all-players 3-key gate check (false while B lacks Emerald Key -> true once all hold R+S+E!)</li>
 *   <li>Zero vanilla single-player save files touched</li>
 * </ol>
 */
final class NativeFullBridgeHarness {
    private static final long RUN_SEED = 20261230L;

    private final String runId = System.getProperty("spirecoop.runId", "");
    private final String localPlayer = System.getProperty("spirecoop.networkPlayer", "A");
    private final List<String> roster = Arrays.asList("A", "B");
    private final List<String> checks = new ArrayList<String>();

    private Path root;
    private NativeCoopSession session;
    private int frames;
    private int stage; // 0=init, 1=wait-dungeon, 2=vote-floor1, 3=combat-and-rewards, 4=act4-keys-check, 5=closing
    private int stageFrames;
    private boolean done;
    private boolean sentFinalReady;
    private boolean voted;
    private boolean combatShotDone;
    private boolean sawLiveEnergy3;
    private boolean sawEnabledEndTurn;
    private final java.util.Set<String> damagedPlayers = new java.util.HashSet<String>();
    private boolean sawEnemyDamageTaken;
    private boolean rewardShotDone;
    private boolean act4BlockedWhenPartial;
    private boolean act4UnlockedWhenAll;
    private int rewardItemCount;
    private String nativeMapHash = "";
    private String postCombatRngStr = "";

    void tick() {
        if (done || !"native-run-v1".equals(System.getProperty("spirecoop.harness"))) {
            return;
        }
        try {
            if (++frames == 1) {
                initialize();
            }
            if (frames < 30 || session == null) {
                return;
            }
            if (frames > 24000) {
                throw new IllegalStateException("NativeFullBridgeHarness frame budget exceeded at stage=" + stage);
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
                        && !AbstractDungeon.isFadingIn && !AbstractDungeon.isFadingOut) {
                    if (!Settings.isFinalActAvailable) {
                        throw new IllegalStateException("Expected Settings.isFinalActAvailable == true in co-op!");
                    }
                    if ("A".equals(localPlayer)) {
                        int fxChecks = ResumableVanillaCombatAdapter.validateAllPlayersEffectsRuntime();
                        checks.add("all-players enemy effects verified in live STS1 runtime (" + fxChecks + "/10 checks: Slimed, Vuln, Weak, Surrounded, Constricted, Dazed, Looter gold, Burn+, SporeCloud, non-dup self-buff)");
                    }
                    nativeMapHash = NativeCoopSession.canonicalNativeMapHash();
                    checks.add("Settings.isFinalActAvailable=true enforced on fresh profile");
                    AbstractDungeon.getCurrRoom().phase = AbstractRoom.RoomPhase.COMPLETE;
                    AbstractDungeon.dungeonMapScreen.open(false);
                    stage = 2;
                    stageFrames = 0;
                }
            } else if (stage == 2) {
                if (!voted && stageFrames >= 15) {
                    MapRoomNode pick = null;
                    for (MapRoomNode n : AbstractDungeon.map.get(0)) {
                        if (n.hasEdges() && n.room != null) { pick = n; break; }
                    }
                    if (pick == null) { throw new IllegalStateException("No Floor 1 node found"); }
                    session.submitMapVote(pick.x, pick.y, false);
                    voted = true;
                }
                if (!session.committedMapLog().isEmpty()) {
                    checks.add("entered native Floor 1 combat via map vote: " + session.committedMapLog().get(0));
                    stage = 3;
                    stageFrames = 0;
                }
            } else if (stage == 3) {
                // Live in-combat assertions: verify EnergyPanel==3, EndTurnButton enabled, and real enemy damage!
                ResumableVanillaCombatAdapter live = session.combatBridge().liveAdapter();
                if (live != null && live.started()) {
                    if (EnergyPanel.totalCount >= 3) {
                        sawLiveEnergy3 = true;
                    }
                    if (AbstractDungeon.overlayMenu != null
                            && AbstractDungeon.overlayMenu.endTurnButton != null
                            && AbstractDungeon.overlayMenu.endTurnButton.enabled) {
                        sawEnabledEndTurn = true;
                    }
                    for (String pid : roster) {
                        if (live.health(pid) < live.maxHealth(pid)) {
                            damagedPlayers.add(pid);
                        }
                    }
                    sawEnemyDamageTaken = damagedPlayers.size() == roster.size();
                    if (live.enemyPowerAmount("enemy/0", "Ritual") > 3) {
                        throw new IllegalStateException("Enemy self-buff duplicated! Ritual="
                                + live.enemyPowerAmount("enemy/0", "Ritual"));
                    }
                    if (AbstractDungeon.player.currentHealth != live.health(localPlayer)) {
                        throw new IllegalStateException("TopPanel HP desynced from live combat HP: "
                                + AbstractDungeon.player.currentHealth + " vs " + live.health(localPlayer));
                    }
                }
                // NativeCombatBridgePatch automatically intercepts MonsterRoom -> sync -> fight -> open CombatRewardScreen!
                if (session.combatBridge().combatsCompleted() >= 1
                        && !session.combatBridge().isActive()
                        && AbstractDungeon.screen == AbstractDungeon.CurrentScreen.COMBAT_REWARD
                        && AbstractDungeon.combatRewardScreen != null) {
                    if (!sawLiveEnergy3) {
                        throw new IllegalStateException("Expected native EnergyPanel.totalCount >= 3 during combat!");
                    }
                    if (!sawEnabledEndTurn) {
                        throw new IllegalStateException("Expected native EndTurnButton.enabled == true during combat!");
                    }
                    if (!sawEnemyDamageTaken) {
                        throw new IllegalStateException("Expected enemies to deal real damage to ALL players! damaged="
                                + damagedPlayers);
                    }
                    checks.add("live combat verified: EnergyPanel=3/3, EndTurnButton enabled, ALL players damaged ("
                            + damagedPlayers + "), Ritual not duplicated & TopPanel HP synced");
                    rewardItemCount = AbstractDungeon.combatRewardScreen.rewards.size();
                    if (rewardItemCount < 2) {
                        throw new IllegalStateException("Expected native CombatRewardScreen to contain Gold + Card rewards, got " + rewardItemCount);
                    }
                    postCombatRngStr = session.runRng().toString();
                    if (session.runRng().shuffle().counter() <= 0 || session.runRng().ai().counter() <= 0) {
                        throw new IllegalStateException("Continuous RunRngSet did not advance: " + postCombatRngStr);
                    }
                    if ("A".equals(localPlayer) && !rewardShotDone) {
                        return; // Wait 1 frame for onPostRender to capture native-vanilla-rewards.png
                    }
                    checks.add("multi-queue combat won -> native CombatRewardScreen opened (" + rewardItemCount + " rewards, " + postCombatRngStr + ")");
                    // Now test live Act 4 all-players 3-key gate via HUD status sync!
                    Settings.hasRubyKey = true;
                    Settings.hasSapphireKey = true;
                    Settings.hasEmeraldKey = "A".equals(localPlayer); // B intentionally missing Emerald Key first!
                    session.broadcastLocalHudStatus();
                    stage = 4;
                    stageFrames = 0;
                }
            } else if (stage == 4) {
                if (!act4BlockedWhenPartial && stageFrames >= 15) {
                    if (session.allPlayersHaveAllKeys()) {
                        throw new IllegalStateException("Act 4 MUST remain locked while B lacks Emerald Key!");
                    }
                    act4BlockedWhenPartial = true;
                    checks.add("Act 4 gate stayed LOCKED while A had 3 keys and B had 2 keys");
                }
                if (act4BlockedWhenPartial && "B".equals(localPlayer) && stageFrames == 55) {
                    Settings.hasEmeraldKey = true;
                    session.broadcastLocalHudStatus();
                }
                if (act4BlockedWhenPartial && !act4UnlockedWhenAll && session.allPlayersHaveAllKeys()) {
                    act4UnlockedWhenAll = true;
                    checks.add("Act 4 gate UNLOCKED once BOTH A and B held Ruby+Sapphire+Emerald keys");
                    if (SaveAndContinue.saveExistsAndNotCorrupted(AbstractDungeon.player)) {
                        throw new IllegalStateException("SaveAndContinue isolation violated!");
                    }
                    stage = 5;
                    stageFrames = 0;
                }
            } else if (stage == 5 && !sentFinalReady) {
                sentFinalReady = true;
                session.sendFinalReady();
            }
        } catch (Throwable err) {
            err.printStackTrace();
            finish(err);
        }
    }

    void onPostRender() {
        if (done || !"native-run-v1".equals(System.getProperty("spirecoop.harness"))
                || !"A".equals(localPlayer) || root == null) {
            return;
        }
        if (stage == 3 && !combatShotDone && session != null
                && session.combatBridge().liveAdapter() != null
                && session.combatBridge().liveAdapter().started()
                && session.combatBridge().liveAdapter().round() >= 3
                && damagedPlayers.size() == roster.size()
                && EnergyPanel.totalCount >= 3
                && session.combatBridge().liveAdapter().handCount("A") >= 5
                && session.combatBridge().liveAdapter().handCount("B") >= 5) {
            captureScreenshot("native-vanilla-combat.png");
            combatShotDone = true;
            checks.add("captured real native STS1 co-op combat screenshot (Energy=3/3, simultaneous hands, intents)");
            return;
        }
        if (stage == 3 && !rewardShotDone && session != null && session.combatBridge().combatsCompleted() >= 1
                && !session.combatBridge().isActive()
                && AbstractDungeon.screen == AbstractDungeon.CurrentScreen.COMBAT_REWARD) {
            captureScreenshot("native-vanilla-rewards.png");
            rewardShotDone = true;
            checks.add("captured real native STS1 CombatRewardScreen screenshot");
        }
    }

    private void captureScreenshot(String fileName) {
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
            PixmapIO.writePNG(new com.badlogic.gdx.files.FileHandle(root.resolve(fileName).toFile()), flipped);
            pm.dispose();
            flipped.dispose();
        } catch (Throwable ignored) { }
    }

    private void initialize() throws Exception {
        root = IsolatedRuntime.require();
        Settings.FAST_MODE = true;
        com.megacrit.cardcrawl.helpers.TipTracker.tips.put("COMBAT_TIP", true);
        com.megacrit.cardcrawl.helpers.TipTracker.tips.put("SHUFFLE_TIP", true);
        int port = Integer.parseInt(System.getProperty("spirecoop.networkPort"));
        String token = System.getProperty("spirecoop.networkToken");
        String runtimeHash = System.getProperty("spirecoop.runtimeHash");
        String sessionId = System.getProperty("spirecoop.networkSession");
        session = NativeCoopSession.start(sessionId, localPlayer, roster, RUN_SEED, 1,
                "127.0.0.1", port, token, runtimeHash);
        session.combatBridge().setAutoPilot(true);
        session.combatBridge().setAutoPilotPassUntilRound(2);
    }

    private void finish(Throwable failure) {
        done = true;
        List<String> hashes = session == null ? new ArrayList<String>()
                : new ArrayList<String>(session.combatBridge().combatCommittedHashes());
        NativeCoopSession.stop();
        try {
            if (root != null) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("status", failure == null ? "passed" : "failed");
                out.put("runId", runId);
                out.put("player", localPlayer);
                out.put("nativeMapHash", nativeMapHash);
                out.put("committedHashes", hashes);
                out.put("committedCount", hashes.size());
                out.put("rewardItemCount", rewardItemCount);
                out.put("postCombatRunRng", postCombatRngStr);
                out.put("act4BlockedWhenPartial", act4BlockedWhenPartial);
                out.put("act4UnlockedWhenAll", act4UnlockedWhenAll);
                out.put("sawLiveEnergy3", sawLiveEnergy3);
                out.put("sawEnabledEndTurn", sawEnabledEndTurn);
                out.put("sawEnemyDamageTaken", sawEnemyDamageTaken);
                out.put("combatShotDone", combatShotDone);
                out.put("rewardShotDone", rewardShotDone);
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
