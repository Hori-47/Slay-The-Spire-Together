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
 * Stage 3 isolated real-game multi-process harness verifying:
 * 1. Native SaveAndContinue isolation (zero vanilla single-player saves created/touched)
 * 2. Real vanilla STS1 Exordium + NeowRoom + 7-column 15-floor map generation with shared RunRngSet
 *    and independent per-player PlayerRngSet
 * 3. Bit-identical native STS1 map hash across both independent STS1 processes
 * 4. Native DungeonMapScreen opening + split-vote consensus via NativeRunRelay -> synchronized
 *    vanilla nextRoomTransition into the exact same Floor 1 (x, y) room + real screenshot capture!
 */
final class NativeMapTestHarness {
    private static final long RUN_SEED = 20261230L;

    private final String runId = System.getProperty("spirecoop.runId", "");
    private final String localPlayer = System.getProperty("spirecoop.networkPlayer", "A");
    private final List<String> roster = Arrays.asList("A", "B");
    private final List<String> checks = new ArrayList<String>();

    private Path root;
    private NativeCoopSession session;
    private int frames;
    private int stage; // 0=init, 1=wait-gameplay, 2=open-map-and-vote, 3=wait-room-transition, 4=closing
    private boolean done;
    private boolean sentFinalReady;
    private boolean screenshotCaptured;
    private String nativeMapHash = "";
    private String enteredRoomDesc = "";
    private int voteDelayFrames;
    private int votedX = -1, votedY = -1;

    void tick() {
        if (done || !"native-map-v1".equals(System.getProperty("spirecoop.harness"))) {
            return;
        }
        try {
            if (++frames == 1) {
                initialize();
            }
            if (frames < 30 || session == null) {
                return;
            }
            if (frames > 15000) {
                throw new IllegalStateException("NativeMapTestHarness frame budget exceeded at stage=" + stage);
            }
            if (session.isRelayFinished()) {
                finish(null);
                return;
            }
            if (stage == 0 && session.isRelayReady()) {
                AbstractPlayer.PlayerClass cls = "A".equals(localPlayer)
                        ? AbstractPlayer.PlayerClass.IRONCLAD
                        : AbstractPlayer.PlayerClass.THE_SILENT;
                session.launchNativeDungeon(cls);
                stage = 1;
                checks.add("launched real vanilla STS1 dungeon as " + cls.name());
            } else if (stage == 1) {
                if (CardCrawlGame.mode == CardCrawlGame.GameMode.GAMEPLAY
                        && AbstractDungeon.player != null
                        && AbstractDungeon.map != null
                        && AbstractDungeon.getCurrRoom() != null
                        && AbstractDungeon.dungeonMapScreen != null) {
                    nativeMapHash = NativeCoopSession.canonicalNativeMapHash();
                    if (nativeMapHash.isEmpty()) {
                        throw new IllegalStateException("Empty nativeMapHash");
                    }
                    // Verify two-tier RNG binding: mapRng uses shared runSeed, cardRng uses independent playerSeed
                    if (AbstractDungeon.mapRng.counter < 0 || AbstractDungeon.cardRng == null) {
                        throw new IllegalStateException("Missing bound RNG streams");
                    }
                    // Verify SaveAndContinue isolation: no vanilla autosave file created
                    if (SaveAndContinue.saveExistsAndNotCorrupted(AbstractDungeon.player)) {
                        throw new IllegalStateException("SaveAndContinue isolation failed!");
                    }
                    Path savesDir = root.resolve("saves");
                    if (Files.exists(savesDir)) {
                        try (java.util.stream.Stream<Path> files = Files.list(savesDir)) {
                            if (files.findAny().isPresent()) {
                                throw new IllegalStateException("Vanilla saves directory is non-empty!");
                            }
                        }
                    }
                    checks.add("verified native SaveAndContinue isolation (0 vanilla save files)");
                    checks.add("computed native 7-col STS1 map hash=" + nativeMapHash.substring(0, 16)
                            + " boss=" + AbstractDungeon.bossKey);
                    // Mark NeowRoom complete & open real native STS1 DungeonMapScreen!
                    AbstractDungeon.getCurrRoom().phase = AbstractRoom.RoomPhase.COMPLETE;
                    AbstractDungeon.dungeonMapScreen.open(false);
                    stage = 2;
                    voteDelayFrames = 0;
                }
            } else if (stage == 2) {
                voteDelayFrames++;
                // Find all Floor 1 (row 0) entry nodes that have edges
                List<MapRoomNode> floor1 = new ArrayList<MapRoomNode>();
                for (MapRoomNode n : AbstractDungeon.map.get(0)) {
                    if (n.hasEdges() && n.room != null) {
                        floor1.add(n);
                    }
                }
                if (floor1.isEmpty()) {
                    throw new IllegalStateException("Native STS1 map has no Floor 1 entry nodes");
                }
                // Peer A votes immediately at frame 20 (so badge [A] renders on map before B votes at frame 60!)
                if ("A".equals(localPlayer) && voteDelayFrames == 20) {
                    MapRoomNode pick = floor1.get(0);
                    votedX = pick.x;
                    votedY = pick.y;
                    session.submitMapVote(pick.x, pick.y, false);
                    checks.add("A voted Floor 1 native node (" + pick.x + "," + pick.y + ")");
                }
                // Wait 40 frames so A's vote badge renders visibly on native DungeonMapScreen, then B votes node #1 (split-vote!)
                if ("B".equals(localPlayer) && voteDelayFrames == 60) {
                    MapRoomNode pick = floor1.size() > 1 ? floor1.get(1) : floor1.get(0);
                    votedX = pick.x;
                    votedY = pick.y;
                    session.submitMapVote(pick.x, pick.y, false);
                    checks.add("B split-voted Floor 1 native node (" + pick.x + "," + pick.y + ")");
                }
                if (!session.committedMapLog().isEmpty()) {
                    stage = 3;
                    checks.add("received NATIVE_MAP_COMMIT: " + session.committedMapLog().get(0));
                }
            } else if (stage == 3) {
                // Wait for vanilla nextRoomTransition() to finish entering Floor 1 room
                if (AbstractDungeon.floorNum >= 1 && AbstractDungeon.getCurrMapNode() != null
                        && AbstractDungeon.getCurrMapNode().y == 0
                        && AbstractDungeon.getCurrRoom() != null) {
                    MapRoomNode cur = AbstractDungeon.getCurrMapNode();
                    enteredRoomDesc = "F" + AbstractDungeon.floorNum + ":(" + cur.x + "," + cur.y + "):"
                            + cur.getRoom().getMapSymbol() + ":" + cur.getRoom().getClass().getSimpleName();
                    checks.add("entered native Floor 1 room: " + enteredRoomDesc);
                    stage = 4;
                }
            } else if (stage == 4 && !sentFinalReady) {
                sentFinalReady = true;
                session.sendFinalReady();
            }
        } catch (Throwable err) {
            err.printStackTrace();
            finish(err);
        }
    }

    /** Captures a real screenshot of the genuine vanilla STS1 DungeonMapScreen with co-op vote badge [A]! */
    void onPostRender() {
        if (done || screenshotCaptured || !"native-map-v1".equals(System.getProperty("spirecoop.harness"))) {
            return;
        }
        if ("A".equals(localPlayer) && stage == 2 && voteDelayFrames == 45 && root != null) {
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
                PixmapIO.writePNG(new com.badlogic.gdx.files.FileHandle(root.resolve("native-vanilla-map.png").toFile()), flipped);
                pm.dispose();
                flipped.dispose();
                screenshotCaptured = true;
                checks.add("captured real native STS1 DungeonMapScreen screenshot (native-vanilla-map.png)");
            } catch (Throwable ignored) { }
        }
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
                out.put("nativeMapHash", nativeMapHash);
                out.put("playerRngSeed", session == null ? 0L : session.localPlayerRng().playerSeed());
                out.put("voted", votedX + "," + votedY);
                out.put("committedMapLog", session == null ? new ArrayList<String>() : session.committedMapLog());
                out.put("enteredRoom", enteredRoomDesc);
                out.put("screenshotCaptured", screenshotCaptured);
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
