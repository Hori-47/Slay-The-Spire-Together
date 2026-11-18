package io.spirecoop.mod;

import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.ui.panels.EnergyPanel;
import io.spirecoop.core.*;
import io.spirecoop.transport.*;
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
    private FramePeer peer;
    private boolean ready, waitSent, networkFinished;
    private long committed, proposed;
    private final String networkPlayer = System.getProperty("spirecoop.networkPlayer", "");
    private final String replayFile = System.getProperty("spirecoop.replayFile", "");
    private final List<String> recordedHashes = new ArrayList<String>();
    private String session() { return System.getProperty("spirecoop.networkSession", "fixture"); }

    void tick() {
        if (done || !"vanilla-combat-v1".equals(System.getProperty("spirecoop.harness"))) { return; }
        try {
            if (++frames == 1) { initialize(); }
            if (frames < 30) { return; }
            if (frames > 9000) { throw new IllegalStateException("Frame budget exceeded"); }
            if (pump == null) { begin(); }
            if (peer != null) { receiveNetwork(); propose(); }
            pump.tick();
            require(AbstractDungeon.player == ambientPlayer && AbstractDungeon.actionManager == ambientManager
                    && AbstractDungeon.currMapNode == ambientNode && EnergyPanel.totalCount == ambientEnergy,
                    "Ambient globals restored after each tick");
            ActionPump.PendingChoice choice = pump.getPendingChoice();
            if (choice != null) {
                if (peer != null && !waitSent) {
                    peer.send(WireMessage.choice(WireMessage.CHOICE_WAIT,
                            new PlayerChoice(session(), choice.getOwnerId(), 5, 1, new byte[0])));
                    waitSent = true;
                }
                require(choice.getActionSequence() == 5 && "B".equals(choice.getOwnerId()), "Correct choice owner");
                require(pump.getCompletedSequence() == 4, "Choice pauses completion");
                if (++choiceFrames == 4 && replayFile.isEmpty()) {
                    PlayerChoice selection = new PlayerChoice(session(), "B", 5, 1,
                            VanillaCombatAdapter.cardPayload("B/spare-1"));
                    if (peer == null) { pump.submitChoice(selection); }
                    else if ("B".equals(networkPlayer)) { peer.send(WireMessage.choice(WireMessage.CHOICE, selection)); }
                }
            }
            for (ActionPump.Completion completion : pump.completionsAfter(checked)) {
                long seq = completion.getSequence();
                int[] hp = {92,83,83,83,83,83,83,83,83};
                int[] ae = {1,1,0,0,0,0,3,3,3};
                int[] be = {3,2,2,1,0,0,3,3,3};
                require(adapter.enemyHealth() == hp[(int)seq-1], "Shared enemy damage at " + seq);
                require(adapter.energy("A") == ae[(int)seq-1] && adapter.energy("B") == be[(int)seq-1], "Independent energy at " + seq);
                require(adapter.vulnerable() == (seq < 7 ? 2 : seq < 9 ? 1 : 0), "Vulnerable ticks once per shared round");
                require(adapter.block("A") == (seq >= 3 && seq < 7 ? 5 : 0), "A block isolation");
                require(adapter.block("B") == (seq >= 7 ? 0 : seq >= 5 ? 13 : seq >= 4 ? 5 : 0), "B block isolation");
                if (seq == 5) {
                    require((choiceFrames >= 4 || !replayFile.isEmpty()) && adapter.discarded("B", "B/spare-1")
                            && adapter.discardCount("B") == 4 && adapter.discardCount("A") == 2,
                            "Original discard consumed owner choice");
                }
                if (seq == 7 || seq == 9) {
                    require(adapter.round() == (seq == 7 ? 2 : 3) && adapter.handCount("A") == 2
                            && adapter.handCount("B") == 2, "Shared new round and original draw/shuffle");
                    require(adapter.health("A") == 80 && adapter.health("B") == 80, "HP remains protected");
                    require(adapter.lastEnemyTarget().equals(seq == 7 ? "A" : "B")
                            && adapter.lastEnemyBlockLoss() == (seq == 7 ? 3 : 0), "Enemy acts against chosen owner");
                    require(adapter.weak("A") == 0 && adapter.weak("B") == (seq == 9 ? 1 : 0), "Enemy debuff owner");
                }
                if (round == 0) { hashes.add(completion.getStateHash()); }
                else { require(hashes.get((int)seq-1).equals(completion.getStateHash()), "Fresh replay hash at " + seq); }
                if (!replayFile.isEmpty()) { require(recordedHashes.get((int)seq-1).equals(completion.getStateHash()), "Recorded TCP replay diverged at " + seq); }
                checked = seq;
                if (peer != null) { peer.send(WireMessage.checksum(session(), networkPlayer, seq, completion.getStateHash())); }
                checks.add("round " + round + " action " + seq + ": damage, energy, block, completion passed");
            }
            if (checked == 9) {
                if (peer != null && !networkFinished) { return; }
                checks.add("round " + round + ": delayed hand selection and owner discard passed");
                if (peer != null) { checks.add("TCP: all nine completion hashes confirmed by both processes"); finish(null); return; }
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
        pump = new ActionPump(session(), adapter);
        if (!replayFile.isEmpty()) { loadReplay(); return; }
        if (!networkPlayer.isEmpty()) {
            if (!"A".equals(networkPlayer) && !"B".equals(networkPlayer)) { throw new IllegalArgumentException("Unknown network player"); }
            peer = new FramePeer(Integer.parseInt(System.getProperty("spirecoop.networkPort")), session(), networkPlayer,
                    System.getProperty("spirecoop.networkToken"), System.getProperty("spirecoop.artifactHash"));
            return;
        }
        String[] owners = {"A", "B", "A", "B", "B", "A", "B", "A", "B"};
        String[] cards = {"A/bash", "B/strike", "A/defend", "B/defend", "B/survivor", "", "", "", ""};
        long[] sequences = {1,1,2,2,3,3,4,4,5};
        for (int i = 0; i < cards.length; i++) {
            pump.submit(new OrderedCommand(i+1, new Command(session(), owners[i], sequences[i],
                    i < 5 ? "PLAY_CARD" : "END_TURN", VanillaCombatAdapter.cardPayload(cards[i]))));
        }
    }

    private void loadReplay() {
        recordedHashes.clear();
        try (java.io.InputStream input = Files.newInputStream(Paths.get(replayFile))) {
            for (int i = 0; i < 19; i++) {
                WireMessage message = BinaryCodec.read(input);
                if (message.getKind() == WireMessage.ORDERED) { pump.submit(message.getOrdered()); }
                else if (message.getKind() == WireMessage.CONFIRMED_CHOICE) { pump.submitChoice(message.getChoice()); }
                else if (message.getKind() == WireMessage.CHECKSUM) {
                    require(session().equals(message.getSessionId()) && "relay".equals(message.getPlayerId())
                            && message.getSequence() == recordedHashes.size() + 1, "Replay checksum order");
                    recordedHashes.add(message.getHash());
                } else { throw new IllegalArgumentException("Unexpected replay frame"); }
            }
            require(input.read() == -1 && recordedHashes.size() == 9 && pump.getAcceptedSequence() == 9, "Complete bounded replay required");
        } catch (java.io.IOException error) { throw new IllegalStateException("Invalid replay", error); }
    }

    private void receiveNetwork() {
        WireMessage message;
        while ((message = peer.poll()) != null) {
            switch (message.getKind()) {
                case WireMessage.READY:
                    require(session().equals(message.getSessionId()), "Ready session");
                    if ("done".equals(message.getPlayerId())) { require(committed == 9, "Final boundary"); networkFinished = true; }
                    else { require(networkPlayer.equals(message.getPlayerId()) && !ready, "Ready player"); ready = true; }
                    break;
                case WireMessage.ORDERED: pump.submit(message.getOrdered()); break;
                case WireMessage.CONFIRMED_CHOICE: pump.submitChoice(message.getChoice()); break;
                case WireMessage.CHECKSUM:
                    require(session().equals(message.getSessionId()) && "relay".equals(message.getPlayerId())
                            && message.getSequence() == committed + 1 && message.getSequence() == checked
                            && message.getHash().equals(pump.getLastCompletedHash()), "Committed checksum matches local game");
                    committed = message.getSequence();
                    if (committed == 9) { peer.send(WireMessage.ready(session(), networkPlayer)); }
                    break;
                default: throw new IllegalStateException("Unexpected relay message");
            }
        }
    }

    private void propose() {
        if (!ready || committed >= 9 || proposed > committed) { return; }
        String[] owners = {"A", "B", "A", "B", "B", "A", "B", "A", "B"};
        String[] cards = {"A/bash", "B/strike", "A/defend", "B/defend", "B/survivor", "", "", "", ""};
        long[] sequences = {1,1,2,2,3,3,4,4,5};
        int index = (int) committed;
        if (owners[index].equals(networkPlayer)) {
            peer.send(WireMessage.command(new Command(session(), networkPlayer, sequences[index], index < 5 ? "PLAY_CARD" : "END_TURN",
                    VanillaCombatAdapter.cardPayload(cards[index]))));
            proposed = committed + 1;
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
        result.put("networkedCombat", peer != null);
        result.put("networkPlayer", networkPlayer);
        result.put("networkSession", session());
        result.put("replayFile", replayFile);
        result.put("committedSequence", committed);
        if (peer != null) { peer.close(); }
        if (failure != null) { result.put("failure", failure.toString()); }
        Settings.FAST_MODE = oldFast;
        try {
            Path temporary = root.resolve("result-" + runId + ".tmp");
            Files.write(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary, root.resolve("result-" + runId + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception error) { error.printStackTrace(); }
    }
}
