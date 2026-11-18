package io.spirecoop.mod;

import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import io.spirecoop.core.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Explicitly gated isolated-process integration test. Never enabled by normal mod loading. */
final class CombatHarness {
    private final List<String> checks = new ArrayList<String>();
    private final List<String> hashes = new ArrayList<String>();
    private final String runId = System.getProperty("spirecoop.runId", "");
    private Path root;
    private VanillaCombatAdapter adapter;
    private ActionPump pump;
    private boolean done;
    private boolean oldFast;
    private int frames, round;
    private long checked;
    private int choiceFrames;
    private Object ambientPlayer, ambientManager, ambientNode;
    private int ambientEnergy;

    void tick() {
        if (done || !"vanilla-combat-v1".equals(System.getProperty("spirecoop.harness"))) { return; }
        try {
            if (++frames == 1) { initialize(); }
            if (frames < 30) { return; }
            if (frames > 9000) { throw new IllegalStateException("Frame budget exceeded"); }
            if (pump == null) { begin(); }
            pump.tick();
            require(AbstractDungeon.player == ambientPlayer && AbstractDungeon.actionManager == ambientManager
                    && AbstractDungeon.currMapNode == ambientNode && EnergyPanel.totalCount == ambientEnergy,
                    "Ambient globals restored after each tick");
            ActionPump.PendingChoice choice = pump.getPendingChoice();
            if (choice != null) {
                require(choice.getActionSequence() == 5 && "B".equals(choice.getOwnerId()), "Correct choice owner");
                require(pump.getCompletedSequence() == 4, "Choice pauses completion");
                if (++choiceFrames == 4) {
                    pump.submitChoice(new PlayerChoice("fixture", "B", 5, 1,
                            VanillaCombatAdapter.cardPayload("B/spare-1")));
                }
            }
            for (ActionPump.Completion completion : pump.completionsAfter(checked)) {
                long seq = completion.getSequence();
                int[] hp = {92,83,83,83,83};
                int[] ae = {1,1,0,0,0};
                int[] be = {3,2,2,1,0};
                require(adapter.enemyHealth() == hp[(int)seq-1], "Shared enemy damage at " + seq);
                require(adapter.energy("A") == ae[(int)seq-1] && adapter.energy("B") == be[(int)seq-1], "Independent energy at " + seq);
                require(adapter.vulnerable() == 2, "Bash vulnerable retained");
                require(adapter.block("A") == (seq >= 3 ? 5 : 0), "A block isolation");
                require(adapter.block("B") == (seq == 5 ? 13 : seq >= 4 ? 5 : 0), "B block isolation");
                if (round == 0) { hashes.add(completion.getStateHash()); }
                else { require(hashes.get((int)seq-1).equals(completion.getStateHash()), "Fresh replay hash at " + seq); }
                checked = seq;
                checks.add("round " + round + " action " + seq + ": damage, energy, block, completion passed");
            }
            if (checked == 5) {
                require(choiceFrames >= 4 && adapter.discarded("B", "B/spare-1")
                        && adapter.discardCount("B") == 4 && adapter.discardCount("A") == 2,
                        "Original discard action consumed owner selection");
                checks.add("round " + round + ": delayed hand selection and owner discard passed");
                if (++round == 2) { finish(null); }
                else { pump = null; checked = 0; choiceFrames = 0; }
            }
        } catch (Throwable failure) { failure.printStackTrace(); finish(failure); }
    }

    private void initialize() throws Exception {
        Path candidate = Paths.get(System.getProperty("spirecoop.testRoot", "")).toRealPath();
        if (!runId.matches("[a-f0-9]{32}") || !candidate.equals(Paths.get("").toRealPath())
                || !candidate.getFileName().toString().equals("isolated-combat-" + runId)
                || !new String(Files.readAllBytes(candidate.resolve("harness-marker.txt")), StandardCharsets.UTF_8).trim().equals(runId)
                || !Paths.get(System.getProperty("user.home")).toRealPath().startsWith(candidate)) {
            throw new IllegalStateException("Isolated harness guard rejected invocation");
        }
        root = candidate;
        oldFast = Settings.FAST_MODE;
        Settings.FAST_MODE = Boolean.parseBoolean(System.getProperty("spirecoop.fastMode", "false"));
        ambientPlayer = AbstractDungeon.player;
        ambientManager = AbstractDungeon.actionManager;
        ambientNode = AbstractDungeon.currMapNode;
        ambientEnergy = EnergyPanel.totalCount;
    }

    private void begin() {
        adapter = new VanillaCombatAdapter();
        pump = new ActionPump("fixture", adapter);
        String[] owners = {"A", "B", "A", "B", "B"};
        String[] cards = {"A/bash", "B/strike", "A/defend", "B/defend", "B/survivor"};
        long[] sequences = {1,1,2,2,3};
        for (int i = 0; i < cards.length; i++) {
            pump.submit(new OrderedCommand(i+1, new Command("fixture", owners[i], sequences[i],
                    "PLAY_CARD", VanillaCombatAdapter.cardPayload(cards[i]))));
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) { throw new IllegalStateException(message); }
    }

    private void finish(Throwable failure) {
        done = true;
        if (root == null) { return; }
        Map<String,Object> result = new LinkedHashMap<String,Object>();
        result.put("runId", runId);
        result.put("artifactSha256", System.getProperty("spirecoop.artifactHash"));
        result.put("status", failure == null ? "passed" : "failed");
        result.put("scope", VanillaCombatAdapter.SCOPE);
        result.put("checks", checks);
        result.put("gameFrames", frames);
        result.put("completedHashes", hashes);
        result.put("fastMode", Settings.FAST_MODE);
        result.put("networkedCombat", false);
        if (failure != null) { result.put("failure", failure.toString()); }
        Settings.FAST_MODE = oldFast;
        try {
            Path temporary = root.resolve("result-" + runId + ".tmp");
            Files.write(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary, root.resolve("result-" + runId + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception error) { error.printStackTrace(); }
    }
}
