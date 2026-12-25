package io.spirecoop.mod;

import basemod.BaseMod;
import basemod.interfaces.PostInitializeSubscriber;
import basemod.interfaces.PostRenderSubscriber;
import basemod.interfaces.PostUpdateSubscriber;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireInitializer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;

/** Diagnostics by default; guarded isolated launches also support the controlled combat prototype. */
@SpireInitializer
public final class SpireCoopMod implements PostInitializeSubscriber,
        PostUpdateSubscriber, PostRenderSubscriber {
    public static final String MOD_ID = "spirecoop";
    private static final Logger LOG = LogManager.getLogger(SpireCoopMod.class.getName());
    private final SnapshotWriter writer = new SnapshotWriter();
    private final DiagnosticsOverlay overlay = new DiagnosticsOverlay();
    private boolean panelVisible;
    private boolean renderingFailed;
    private List<String> loadedMods;
    private final CombatHarness harness = new CombatHarness();
    private final MultiQueueCombatHarness multiQueue = new MultiQueueCombatHarness();
    private final MultiQueueArena multiQueueArena = new MultiQueueArena();
    private final CoopRunArena coopRunArena = new CoopRunArena();
    private final CoopMainMenuUI coopMainMenu = new CoopMainMenuUI(coopRunArena);
    private final SandboxArena sandbox = new SandboxArena();
    private final RecordedBattleHarness recordedBattle = new RecordedBattleHarness();
    private final NativeSyncCombatHarness nativeSyncHarness = new NativeSyncCombatHarness();
    private final NativeMapTestHarness nativeMapHarness = new NativeMapTestHarness();
    private final NativeRoomsTestHarness nativeRoomsHarness = new NativeRoomsTestHarness();
    private final NativeFullBridgeHarness nativeFullBridgeHarness = new NativeFullBridgeHarness();

    public static void initialize() {
        BaseMod.subscribe(new SpireCoopMod());
    }

    @Override
    public void receivePostInitialize() {
        loadedMods = SnapshotCollector.loadedModIds();
        LOG.info("Spire Coop loaded. Press F7 or click CO-OP MULTIPLAYER on the Main Menu to host/join a 2-4 player vanilla co-op run.");
        LOG.info("F8: diagnostic panel; F9: read-only JSON snapshot. Output: " + writer.directory());
        LOG.info("Target scope: vanilla content only. This build does not enforce content restrictions.");
        LOG.info("Loaded mods: " + loadedMods);
        for (String id : loadedMods) {
            if (!MOD_ID.equalsIgnoreCase(id) && !"basemod".equalsIgnoreCase(id)
                    && !"modthespire".equalsIgnoreCase(id)) {
                LOG.warn("Other mod detected: " + id
                        + ". This project's target is vanilla content; compatibility is not verified."
                        + " No mods have been disabled or changed.");
            }
        }
    }

    @Override
    public void receivePostUpdate() {
        harness.tick();
        multiQueue.tick();
        multiQueueArena.tick();
        coopRunArena.tick();
        coopMainMenu.tick();
        sandbox.tick();
        recordedBattle.tick();
        nativeSyncHarness.tick();
        NativeCoopSession activeNative = NativeCoopSession.get();
        if (activeNative != null) {
            activeNative.tick();
        }
        nativeMapHarness.tick();
        nativeRoomsHarness.tick();
        nativeFullBridgeHarness.tick();
        if (Gdx.input == null) {
            return;
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.F8)) {
            panelVisible = !panelVisible;
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.F9)) {
            try {
                // Copy primitive values on the game thread; the writer never touches live game objects.
                writer.write(SnapshotCollector.capture(loadedMods));
            } catch (RuntimeException exception) {
                writer.reportFailure("Snapshot capture failed: " + exception.getClass().getSimpleName());
                LOG.error("Could not capture diagnostic snapshot", exception);
            }
        }
    }

    @Override
    public void receivePostRender(SpriteBatch batch) {
        sandbox.render(batch);
        multiQueueArena.render(batch);
        coopRunArena.render(batch);
        coopMainMenu.render(batch);
        nativeMapHarness.onPostRender();
        nativeRoomsHarness.onPostRender();
        nativeFullBridgeHarness.onPostRender();
        if (!panelVisible || renderingFailed) {
            return;
        }
        try {
            overlay.render(batch, writer.status());
        } catch (RuntimeException exception) {
            // A diagnostic UI failure must not break a run or spam an error every frame.
            renderingFailed = true;
            LOG.error("Diagnostic overlay disabled after rendering error; F9 remains available", exception);
        }
    }
}
