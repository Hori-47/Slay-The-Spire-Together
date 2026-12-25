package io.spirecoop.mod;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.utils.ScreenUtils;
import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.FontHelper;
import io.spirecoop.core.AsyncActionAdapter;
import io.spirecoop.core.Checksums;
import io.spirecoop.core.Command;
import io.spirecoop.core.PlayerActionQueues;
import io.spirecoop.core.PlayerChoice;
import io.spirecoop.core.PlayerQueueDriver;
import io.spirecoop.transport.SchedulerPeer;
import io.spirecoop.transport.SchedulerWire;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Interactive & automated playable multi-queue co-op combat arena backed directly by
 * PlayerQueueDriver + ResumableVanillaCombatAdapter + SchedulerPeer.
 * Supports clicking/keying cards, multi-enemy targeting (click enemy or Tab),
 * potions (click potion bar or F1-F3), concurrent choice resolution, and end turn (E).
 */
final class MultiQueueArena {
    private static boolean active;
    private Path root;
    private ResumableVanillaCombatAdapter adapter;
    private PlayerQueueDriver driver;
    private SchedulerPeer peer;
    private Texture pixel;
    private BitmapFont font;
    private boolean ownsFont, initialCapture, done, oldFast;
    private Throwable failure;
    private int frames, finalFrames;

    private String sessionId;
    private String localPlayer;
    private String selectedEnemyId = "enemy/0";
    private boolean ready, networkFinished, sentFinalReady, startSent;
    private long clientSeq, reportedAction;
    private int committedCount;
    private int unconfirmedLocalSubmits;
    private long submittedChoiceAction;
    private final java.util.Set<Long> myQueuedActions = new java.util.HashSet<Long>();
    private final Map<Long, PlayerActionQueues.Kind> boundaryKinds = new LinkedHashMap<Long, PlayerActionQueues.Kind>();
    private final List<String> committedHashes = new ArrayList<String>();

    static boolean isActive() { return active; }

    void tick() {
        String mode = System.getProperty("spirecoop.mqArena");
        if (mode == null || done) { return; }
        try {
            if (++frames == 1) {
                root = IsolatedRuntime.require();
                oldFast = Settings.FAST_MODE;
                Settings.FAST_MODE = Boolean.parseBoolean(System.getProperty("spirecoop.fastMode", "false"));
            }
            if (frames < 30) { return; }
            if (driver == null) {
                initSession();
                active = true;
            }
            pollNetwork();
            if (networkFinished) { return; }

            if (ready && !sentFinalReady) {
                if (!adapter.started()) {
                    if ("A".equals(localPlayer) && !startSent) {
                        peer.send(SchedulerWire.command(new Command(sessionId, localPlayer, ++clientSeq, "START_BATTLE", new byte[0])));
                        startSent = true;
                        unconfirmedLocalSubmits++;
                    }
                } else if ("auto".equals(mode)) {
                    if (frames > 18000) { throw new IllegalStateException("MultiQueueArena frame budget exceeded"); }
                    driveAutoInput();
                } else {
                    handleManualInput();
                }
            }

            long before = driver.acceptedEvent();
            driver.tick();
            long after = driver.acceptedEvent();
            if (after > before && boundaryKinds.containsKey(after)) {
                String hash = Checksums.sha256(driver.canonicalBytes());
                peer.send(SchedulerWire.checksum(sessionId, localPlayer, after, hash));
                reportedAction = 0;
            }

            long activeAction = driver.activeAction();
            AsyncActionAdapter.Progress obs = driver.observation();
            if (activeAction != 0 && obs != null && reportedAction != activeAction) {
                if (obs.getStatus() == AsyncActionAdapter.Status.WAITING_CHOICE) {
                    peer.send(SchedulerWire.pauseReport(sessionId, localPlayer, activeAction, obs.getChoiceId(), obs.getOwnerId()));
                    reportedAction = activeAction;
                } else if (obs.getStatus() == AsyncActionAdapter.Status.COMPLETE) {
                    peer.send(SchedulerWire.completeReport(sessionId, localPlayer, activeAction, adapter.finished()));
                    reportedAction = activeAction;
                }
            }
        } catch (Throwable error) {
            error.printStackTrace();
            failure = error;
        }
    }

    private void initSession() {
        sessionId = System.getProperty("spirecoop.networkSession");
        localPlayer = System.getProperty("spirecoop.networkPlayer");
        String fixture = System.getProperty("spirecoop.mqFixture", "arena-coop");
        adapter = new ResumableVanillaCombatAdapter(fixture, 1L);
        driver = new PlayerQueueDriver(sessionId, 1L, adapter.playerIds(), 4096, 512, adapter);
        selectedEnemyId = adapter.firstLivingEnemyId();
        peer = new SchedulerPeer(
                Integer.parseInt(System.getProperty("spirecoop.networkPort")),
                sessionId,
                localPlayer,
                System.getProperty("spirecoop.networkToken"),
                System.getProperty("spirecoop.runtimeHash"));
    }

    private void pollNetwork() {
        SchedulerWire msg;
        while ((msg = peer.poll()) != null) {
            switch (msg.kind) {
                case SchedulerWire.READY:
                    if ("done".equals(msg.playerId)) {
                        networkFinished = true;
                    } else {
                        ready = true;
                    }
                    break;
                case SchedulerWire.EVENT:
                    driver.submit(msg.event);
                    if (msg.event.kind == PlayerActionQueues.Kind.ENQUEUE
                            && localPlayer.equals(msg.event.command.getPlayerId())) {
                        if (unconfirmedLocalSubmits > 0) { unconfirmedLocalSubmits--; }
                        myQueuedActions.add(msg.event.action);
                    } else if (msg.event.kind == PlayerActionQueues.Kind.COMPLETE) {
                        myQueuedActions.remove(msg.event.action);
                        if (submittedChoiceAction == msg.event.action) { submittedChoiceAction = 0L; }
                    }
                    if (msg.event.kind == PlayerActionQueues.Kind.PAUSE
                            || msg.event.kind == PlayerActionQueues.Kind.COMPLETE
                            || msg.event.kind == PlayerActionQueues.Kind.END_COMBAT) {
                        boundaryKinds.put(msg.event.sequence, msg.event.kind);
                    }
                    break;
                case SchedulerWire.COMMITTED:
                    committedCount++;
                    committedHashes.add(msg.hash);
                    ensureLivingTargetSelected();
                    if (boundaryKinds.get(msg.sequence) == PlayerActionQueues.Kind.END_COMBAT && !sentFinalReady) {
                        peer.send(SchedulerWire.ready(sessionId, localPlayer));
                        sentFinalReady = true;
                    }
                    break;
                default:
                    throw new IllegalStateException("Unexpected scheduler wire kind: " + msg.kind);
            }
        }
    }

    private void ensureLivingTargetSelected() {
        if (!adapter.enemyAlive(selectedEnemyId)) {
            selectedEnemyId = adapter.firstLivingEnemyId();
        }
    }

    private void cycleTarget() {
        List<String> ids = adapter.enemyIds();
        int start = Math.max(0, ids.indexOf(selectedEnemyId));
        for (int i = 1; i <= ids.size(); i++) {
            String candidate = ids.get((start + i) % ids.size());
            if (adapter.enemyAlive(candidate)) {
                selectedEnemyId = candidate;
                return;
            }
        }
    }

    private boolean localBusy() {
        return unconfirmedLocalSubmits > 0 || !myQueuedActions.isEmpty();
    }

    private void driveAutoInput() {
        if (adapter.finished() || driver.activeAction() != 0) { return; }
        if (adapter.isOwnerSuspended(localPlayer)) {
            long suspendedId = adapter.suspendedActionId(localPlayer);
            if (suspendedId != 0L && submittedChoiceAction != suspendedId) {
                List<String> hand = adapter.handIds(localPlayer);
                if (!hand.isEmpty()) {
                    submitChoice(hand.get(0));
                }
            }
            return;
        }
        if (localBusy() || adapter.ended(localPlayer)) { return; }
        boolean teammateBusy = "A".equals(localPlayer)
                ? (!adapter.ended("B") && !adapter.isOwnerSuspended("B") && committedCount % 2 == 0)
                : (!adapter.ended("A") && !adapter.isOwnerSuspended("A") && committedCount % 2 == 1);
        if (teammateBusy) { return; }

        ensureLivingTargetSelected();
        for (int slot = 0; slot < adapter.potionSlots(localPlayer); slot++) {
            if (adapter.canUsePotion(localPlayer, slot)) {
                submitPotion(slot);
                return;
            }
        }
        String cardId = adapter.automaticPlayCard(localPlayer, selectedEnemyId);
        if (cardId != null) {
            submitCard(cardId);
            return;
        }
        submitEndTurn();
    }

    private void handleManualInput() {
        if (adapter.finished()) { return; }
        if (Gdx.input.isKeyJustPressed(Input.Keys.TAB)) {
            cycleTarget();
            return;
        }
        boolean choosing = adapter.isOwnerSuspended(localPlayer);
        if (!choosing && localBusy()) { return; }
        if (choosing && submittedChoiceAction == adapter.suspendedActionId(localPlayer)) { return; }
        List<String> cards = adapter.handIds(localPlayer);
        int[] keys = {Input.Keys.NUM_1, Input.Keys.NUM_2, Input.Keys.NUM_3, Input.Keys.NUM_4, Input.Keys.NUM_5,
                Input.Keys.NUM_6, Input.Keys.NUM_7, Input.Keys.NUM_8, Input.Keys.NUM_9, Input.Keys.NUM_0};
        for (int i = 0; i < cards.size() && i < keys.length; i++) {
            if (Gdx.input.isKeyJustPressed(keys[i])) {
                if (choosing) { submitChoice(cards.get(i)); }
                else { submitCard(cards.get(i)); }
                return;
            }
        }
        if (!choosing && !adapter.ended(localPlayer)) {
            int[] potionKeys = {Input.Keys.F1, Input.Keys.F2, Input.Keys.F3};
            for (int slot = 0; slot < Math.min(3, adapter.potionSlots(localPlayer)); slot++) {
                if (Gdx.input.isKeyJustPressed(potionKeys[slot]) && adapter.canUsePotion(localPlayer, slot)) {
                    submitPotion(slot);
                    return;
                }
            }
            if (Gdx.input.isKeyJustPressed(Input.Keys.E)) {
                submitEndTurn();
                return;
            }
        }
        if (Gdx.input.justTouched()) {
            float x = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
            float y = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
            // End turn button
            if (!choosing && !adapter.ended(localPlayer) && x > 0.83f && x < 0.96f && y > 0.34f && y < 0.42f) {
                submitEndTurn();
                return;
            }
            // Potion bar clicks
            if (!choosing && !adapter.ended(localPlayer) && y > 0.84f && y < 0.90f) {
                for (int slot = 0; slot < Math.min(3, adapter.potionSlots(localPlayer)); slot++) {
                    float px = 0.44f + slot * 0.12f;
                    if (x >= px && x <= px + 0.11f && adapter.canUsePotion(localPlayer, slot)) {
                        submitPotion(slot);
                        return;
                    }
                }
            }
            // Enemy target clicks
            if (y > 0.44f && y < 0.72f && x > 0.56f) {
                List<String> eIds = adapter.enemyIds();
                for (int i = 0; i < eIds.size(); i++) {
                    float ex = 0.64f + i * 0.17f;
                    if (Math.abs(x - ex) < 0.08f && adapter.enemyAlive(eIds.get(i))) {
                        selectedEnemyId = eIds.get(i);
                        return;
                    }
                }
            }
            // Hand card clicks
            if (y > 0.05f && y < 0.33f) {
                float spacing = cards.size() > 6 ? 0.095f : 0.125f;
                for (int i = 0; i < cards.size(); i++) {
                    float cx = 0.5f + (i - (cards.size() - 1) / 2.0f) * spacing;
                    if (Math.abs(x - cx) < spacing * 0.48f) {
                        if (choosing) { submitChoice(cards.get(i)); }
                        else { submitCard(cards.get(i)); }
                        return;
                    }
                }
            }
        }
    }

    private void submitCard(String cardId) {
        ensureLivingTargetSelected();
        String target = adapter.cardNeedsTarget(localPlayer, cardId) ? selectedEnemyId : "";
        if (!adapter.canPlay(localPlayer, cardId, target)) { return; }
        byte[] payload = adapter.playPayload(localPlayer, cardId, target);
        peer.send(SchedulerWire.command(new Command(sessionId, localPlayer, ++clientSeq, "PLAY_CARD", payload)));
        unconfirmedLocalSubmits++;
    }

    private void submitPotion(int slot) {
        ensureLivingTargetSelected();
        if (!adapter.canUsePotion(localPlayer, slot)) { return; }
        String target = adapter.potionNeedsTarget(localPlayer, slot) ? selectedEnemyId : "";
        byte[] payload = adapter.potionPayload(localPlayer, slot, target);
        peer.send(SchedulerWire.command(new Command(sessionId, localPlayer, ++clientSeq, "USE_POTION", payload)));
        unconfirmedLocalSubmits++;
    }

    private void submitChoice(String cardId) {
        long actionId = adapter.suspendedActionId(localPlayer);
        if (actionId == 0L || submittedChoiceAction == actionId) { return; }
        peer.send(SchedulerWire.choice(new PlayerChoice(sessionId, localPlayer, actionId, 1,
                ResumableVanillaCombatAdapter.cardPayload(cardId))));
        submittedChoiceAction = actionId;
    }

    private void submitEndTurn() {
        if (adapter.ended(localPlayer) || adapter.isOwnerSuspended(localPlayer)) { return; }
        peer.send(SchedulerWire.command(new Command(sessionId, localPlayer, ++clientSeq, "END_TURN", new byte[0])));
        unconfirmedLocalSubmits++;
    }

    void render(SpriteBatch batch) {
        if (root == null || done || (adapter == null && failure == null)) { return; }
        try {
            ensureGraphics();
            float w = Settings.WIDTH, h = Settings.HEIGHT;
            batch.setColor(new Color(0.025f, 0.035f, 0.06f, 1));
            batch.draw(pixel, 0, 0, w, h);
            batch.setColor(new Color(0.07f, 0.10f, 0.16f, 1));
            batch.draw(pixel, w * 0.04f, h * 0.44f, w * 0.92f, h * 0.39f);
            batch.setColor(Color.WHITE);
            text(batch, "Spire Co-op · Multi-Queue Arena", w * 0.05f, h * 0.96f, new Color(0.95f, 0.78f, 0.4f, 1));
            if (adapter != null) {
                // Draw target highlight under selected enemy
                List<String> eIds = adapter.enemyIds();
                for (int i = 0; i < eIds.size(); i++) {
                    String eid = eIds.get(i);
                    if (eid.equals(selectedEnemyId) && adapter.enemyAlive(eid)) {
                        batch.setColor(new Color(0.95f, 0.30f, 0.25f, 0.25f));
                        batch.draw(pixel, w * (0.57f + i * 0.17f), h * 0.45f, w * 0.14f, h * 0.26f);
                        batch.setColor(Color.WHITE);
                    }
                }
                adapter.renderBattle(batch, localPlayer);

                // Player status HUD
                List<String> pIds = adapter.playerIds();
                for (int i = 0; i < pIds.size(); i++) {
                    String pid = pIds.get(i);
                    String tag = adapter.isOwnerSuspended(pid) ? "[CHOICE]"
                            : adapter.ended(pid) ? "[ENDED]" : "[READY]";
                    String line = pid + " " + adapter.playerClassName(pid)
                            + "  HP:" + adapter.health(pid) + "/" + adapter.maxHealth(pid)
                            + "  E:" + adapter.energy(pid)
                            + "  BLK:" + adapter.block(pid)
                            + "  " + tag;
                    Color c = pid.equals(localPlayer) ? new Color(0.6f, 0.95f, 0.7f, 1) : Color.WHITE;
                    text(batch, line, w * 0.06f, h * (0.80f - i * 0.045f), c);
                }

                // Enemy status + STS2-style intent target preview
                for (int i = 0; i < eIds.size(); i++) {
                    String eid = eIds.get(i);
                    if (!adapter.enemyAlive(eid)) { continue; }
                    String mark = eid.equals(selectedEnemyId) ? "* " : "  ";
                    String line = mark + eid + "  HP:" + adapter.enemyHealth(eid) + "/" + adapter.enemyMaxHealth(eid)
                            + "  Vuln:" + adapter.vulnerable(eid)
                            + "  Intent-> " + adapter.enemyIntentTarget(eid) + " (" + adapter.enemyIntentLabel(eid) + ")";
                    text(batch, line, w * 0.54f, h * (0.80f - i * 0.045f),
                            eid.equals(selectedEnemyId) ? new Color(1.0f, 0.85f, 0.45f, 1) : Color.WHITE);
                }

                // Potion bar for local player
                for (int slot = 0; slot < Math.min(3, adapter.potionSlots(localPlayer)); slot++) {
                    boolean usable = adapter.canUsePotion(localPlayer, slot);
                    batch.setColor(usable ? new Color(0.24f, 0.22f, 0.48f, 1) : new Color(0.12f, 0.14f, 0.18f, 1));
                    batch.draw(pixel, w * (0.44f + slot * 0.12f), h * 0.84f, w * 0.11f, h * 0.055f);
                    batch.setColor(Color.WHITE);
                    text(batch, "F" + (slot + 1) + ":" + adapter.potionName(localPlayer, slot),
                            w * (0.445f + slot * 0.12f), h * 0.885f, usable ? Color.WHITE : Color.GRAY);
                }

                // Round / status bar
                String status = adapter.won() ? "VICTORY"
                        : adapter.defeated() ? "DEFEAT"
                        : adapter.isOwnerSuspended(localPlayer) ? "SELECT A CARD TO DISCARD (1-9 or click)"
                        : adapter.ended(localPlayer) ? "WAITING FOR TEAMMATES"
                        : "YOUR TURN (1-9:Card  Tab:Target  F1-F3:Potion  E:End)";
                text(batch, "Round " + adapter.round() + "  Player " + localPlayer
                        + "  Draw:" + adapter.drawCount(localPlayer) + "  Discard:" + adapter.discardCount(localPlayer)
                        + "  |  " + status, w * 0.05f, h * 0.40f, new Color(0.55f, 0.85f, 1, 1));

                // End turn button
                boolean canEnd = adapter.started() && !adapter.finished() && !adapter.ended(localPlayer)
                        && !adapter.isOwnerSuspended(localPlayer) && !localBusy();
                batch.setColor(canEnd ? new Color(0.20f, 0.38f, 0.28f, 1) : new Color(0.12f, 0.15f, 0.18f, 1));
                batch.draw(pixel, w * 0.83f, h * 0.34f, w * 0.13f, h * 0.075f);
                batch.setColor(Color.WHITE);
                text(batch, "End Turn [E]", w * 0.845f, h * 0.39f, Color.WHITE);
                text(batch, "Synced boundaries: " + committedCount, w * 0.80f, h * 0.96f, Color.LIGHT_GRAY);
            }
            if (failure != null) {
                text(batch, "ERROR: " + failure.getMessage(), w * 0.05f, h * 0.34f, Color.SALMON);
            }
            if (!initialCapture && adapter != null && adapter.started()) {
                capture(batch, "mq-arena-initial.png");
                initialCapture = true;
            }
            if (failure != null || (networkFinished && ++finalFrames >= 15)) {
                capture(batch, "mq-arena-final.png");
                finish();
            }
        } catch (Throwable error) {
            error.printStackTrace();
            failure = error;
            finish();
        } finally {
            batch.setColor(Color.WHITE);
        }
    }

    private void ensureGraphics() {
        if (pixel == null) {
            Pixmap map = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
            map.setColor(Color.WHITE);
            map.fill();
            pixel = new Texture(map);
            map.dispose();
            Path winFont = Paths.get(System.getenv("WINDIR"), "Fonts", "msyh.ttc");
            if (Files.exists(winFont)) {
                FreeTypeFontGenerator generator = new FreeTypeFontGenerator(Gdx.files.absolute(winFont.toString()));
                try {
                    FreeTypeFontGenerator.FreeTypeFontParameter params = new FreeTypeFontGenerator.FreeTypeFontParameter();
                    params.size = Math.max(14, Math.round(20 * Settings.scale));
                    params.characters = FreeTypeFontGenerator.DEFAULT_CHARS + "空·";
                    font = generator.generateFont(params);
                    ownsFont = true;
                } finally {
                    generator.dispose();
                }
            } else {
                font = FontHelper.tipBodyFont;
            }
        }
    }

    private void text(SpriteBatch batch, String value, float x, float y, Color color) {
        FontHelper.renderFontLeftTopAligned(batch, font, value, x, y, color);
    }

    private void capture(SpriteBatch batch, String name) throws Exception {
        batch.end();
        Pixmap image = null;
        try {
            int width = Gdx.graphics.getWidth(), height = Gdx.graphics.getHeight();
            image = new Pixmap(width, height, Pixmap.Format.RGBA8888);
            image.getPixels().put(ScreenUtils.getFrameBufferPixels(0, 0, width, height, true));
            image.getPixels().position(0);
            PixmapIO.writePNG(Gdx.files.absolute(root.resolve(name).toString()), image);
        } finally {
            if (image != null) { image.dispose(); }
            batch.begin();
        }
    }

    private void finish() {
        if (done || root == null) { return; }
        done = true;
        active = false;
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        boolean passed = failure == null && networkFinished && adapter != null && adapter.won();
        result.put("runId", System.getProperty("spirecoop.runId"));
        result.put("artifactSha256", System.getProperty("spirecoop.artifactHash"));
        result.put("runtimeSha256", System.getProperty("spirecoop.runtimeHash"));
        result.put("scope", "multi-queue-interactive-arena");
        result.put("fixture", System.getProperty("spirecoop.mqFixture", "arena-coop"));
        result.put("status", passed ? "passed" : "failed");
        result.put("gameFrames", frames);
        result.put("networkedCombat", true);
        result.put("networkPlayer", localPlayer);
        result.put("networkSession", sessionId);
        result.put("checks", Arrays.asList(
                "multi-queue PlayerQueueDriver + ResumableVanillaCombatAdapter interactive arena",
                "native rendering, multi-enemy intent preview, potions, victory completion"));
        result.put("committedBoundaries", committedCount);
        result.put("completedHashes", committedHashes);
        result.put("battleWon", passed);
        if (failure != null) { result.put("failure", failure.toString()); }
        if (peer != null) { peer.close(); }
        if (ownsFont && font != null) { font.dispose(); }
        if (pixel != null) { pixel.dispose(); }
        Settings.FAST_MODE = oldFast;
        try {
            Path temporary = root.resolve("result-" + System.getProperty("spirecoop.runId") + ".tmp");
            Files.write(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary, root.resolve("result-" + System.getProperty("spirecoop.runId") + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception error) {
            error.printStackTrace();
        }
    }
}
