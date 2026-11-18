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
    private final CombatScenario scenario = new CombatScenario();
    private final boolean generated = scenario.generated();
    private Path root;
    private VanillaCombatAdapter adapter;
    private ActionPump pump;
    private boolean done;
    private boolean oldFast;
    private int frames, round;
    private long checked;
    private int choiceFrames;
    private Object ambientPlayer, ambientManager, ambientNode, ambientDeathScreen;
    private int ambientEnergy, ambientPoisonKills;
    private FramePeer peer;
    private boolean ready, waitSent, networkFinished;
    private long committed, proposed;
    private final String networkPlayer = System.getProperty("spirecoop.networkPlayer", "");
    private final String replayFile = System.getProperty("spirecoop.replayFile", "");
    private final List<String> recordedHashes = new ArrayList<String>();
    private String session() { return System.getProperty("spirecoop.networkSession", "fixture"); }

    void tick() {
        if (done || System.getProperty("spirecoop.replayKind") != null || System.getProperty("spirecoop.sandbox") != null || !"vanilla-combat-v1".equals(System.getProperty("spirecoop.harness"))) { return; }
        try {
            if (++frames == 1) { initialize(); }
            if (frames < 30) { return; }
            if (frames > 9000) { throw new IllegalStateException("Frame budget exceeded"); }
            if (pump == null) { begin(); }
            if (peer != null) { receiveNetwork(); propose(); }
            else if (replayFile.isEmpty() && checked<9 && proposed==checked) {
                pump.submit(new OrderedCommand(checked+1,scenario.command((int)checked,session(),adapter))); proposed++;
            }
            pump.tick();
            require(AbstractDungeon.player == ambientPlayer && AbstractDungeon.actionManager == ambientManager
                    && AbstractDungeon.currMapNode == ambientNode && EnergyPanel.totalCount == ambientEnergy
                    && com.megacrit.cardcrawl.characters.AbstractPlayer.poisonKillCount == ambientPoisonKills
                    && AbstractDungeon.deathScreen == ambientDeathScreen,
                    "Ambient globals restored after each tick");
            ActionPump.PendingChoice choice = pump.getPendingChoice();
            if (choice != null) {
                if (peer != null && !waitSent) {
                    peer.send(WireMessage.choice(WireMessage.CHOICE_WAIT,
                            new PlayerChoice(session(), choice.getOwnerId(), 5, 1, new byte[0])));
                    waitSent = true;
                }
                require(scenario.choice() && choice.getActionSequence() == 5 && scenario.choiceOwner().equals(choice.getOwnerId()), "Correct choice owner");
                require(pump.getCompletedSequence() == 4, "Choice pauses completion");
                if (++choiceFrames == 4 && replayFile.isEmpty()) {
                    PlayerChoice selection = new PlayerChoice(session(), scenario.choiceOwner(), 5, 1,
                            VanillaCombatAdapter.cardPayload(scenario.choiceCard()));
                    if (peer == null) { pump.submitChoice(selection); }
                    else if (scenario.choiceOwner().equals(networkPlayer)) { peer.send(WireMessage.choice(WireMessage.CHOICE, selection)); }
                }
            }
            for (ActionPump.Completion completion : pump.completionsAfter(checked)) {
                long seq = completion.getSequence();
                if (peer != null) { StateTraceRecorder.record(adapter,seq,completion.getStateHash()); }
                if (scenario.starter()) { checkStarter(seq); } else if (scenario.players()>2) { checkParty(seq); } else if (scenario.death()) { checkDeath(seq); } else if (scenario.targets()) { checkTargets(seq); } else if (scenario.poison()) { checkPoison(seq); } else if (generated) { checkGenerated(seq); } else {
                int[] hp = {92,83,83,83,83,83,83,83,83};
                int[] ae = {1,1,0,0,0,0,3,3,3};
                int[] be = {3,2,2,1,0,0,3,3,3};
                require(adapter.enemyHealth() == hp[(int)seq-1], "Shared enemy damage at " + seq);
                require(adapter.energy("A") == ae[(int)seq-1] && adapter.energy("B") == be[(int)seq-1], "Independent energy at " + seq);
                require(adapter.vulnerable() == (seq < 7 ? 2 : seq < 9 ? 1 : 0), "Vulnerable ticks once per shared round");
                require(adapter.block("A") == (seq >= 3 && seq < 7 ? 5 : 0), "A block isolation");
                require(adapter.block("B") == (seq >= 7 ? 0 : seq >= 5 ? 13 : seq >= 4 ? 5 : 0), "B block isolation");
                if (seq == 5) {
                    require(!replayFile.isEmpty() || choiceFrames >= (peer != null && "A".equals(networkPlayer) ? 1 : 4),
                            "Choice owner delays submission; observer only needs to reach waiting point");
                    require(adapter.discarded("B", "B/spare-1") && adapter.discardCount("B") == 4 && adapter.discardCount("A") == 2,
                            "Original discard consumed owner choice: A=" + adapter.discardCount("A") + " B=" + adapter.discardCount("B"));
                }
                if (seq == 7 || seq == 9) {
                    require(adapter.round() == (seq == 7 ? 2 : 3) && adapter.handCount("A") == 2
                            && adapter.handCount("B") == 2, "Shared new round and original draw/shuffle");
                    require(adapter.health("A") == 80 && adapter.health("B") == 70, "HP remains protected");
                    require(adapter.lastEnemyTarget().equals(seq == 7 ? "A" : "B")
                            && adapter.lastEnemyBlockLoss() == (seq == 7 ? 3 : 0), "Enemy acts against chosen owner");
                    require(adapter.weak("A") == 0 && adapter.weak("B") == (seq == 9 ? 1 : 0), "Enemy debuff owner");
                }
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
                checks.add("round " + round + ": " + scenario.name + " assertions and replay passed");
                if (peer != null) { checks.add("TCP: all nine completion hashes confirmed by both processes"); finish(null); return; }
                if (++round == 2) { finish(null); }
                else { pump = null; checked = 0; proposed=0; choiceFrames = 0; }
            }
        } catch (Throwable failure) { failure.printStackTrace(); finish(failure); }
    }

    private void initialize() throws Exception {
        root = IsolatedRuntime.require();
        oldFast = Settings.FAST_MODE;
        Settings.FAST_MODE = Boolean.parseBoolean(System.getProperty("spirecoop.fastMode", "false"));
        ambientPlayer = AbstractDungeon.player;
        ambientManager = AbstractDungeon.actionManager;
        ambientNode = AbstractDungeon.currMapNode;
        ambientDeathScreen = AbstractDungeon.deathScreen;
        ambientEnergy = EnergyPanel.totalCount;
        ambientPoisonKills = com.megacrit.cardcrawl.characters.AbstractPlayer.poisonKillCount;
    }

    private void begin() {
        adapter = new VanillaCombatAdapter();
        pump = new ActionPump(session(), adapter);
        if (!replayFile.isEmpty()) { loadReplay(); return; }
        if (!networkPlayer.isEmpty()) {
            if (!adapter.hasPlayer(networkPlayer)) { throw new IllegalArgumentException("Unknown network player"); }
            peer = new FramePeer(Integer.parseInt(System.getProperty("spirecoop.networkPort")), session(), networkPlayer,
                    System.getProperty("spirecoop.networkToken"), System.getProperty("spirecoop.runtimeHash"));
            return;
        }
    }

    private void loadReplay() {
        recordedHashes.clear();
        try (java.io.InputStream input = Files.newInputStream(Paths.get(replayFile))) {
            for (int i = 0; i < scenario.recordingFrames(); i++) {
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
        // Dynamic pilot decisions must not inspect a teammate's state while its previous action is running.
        if (!scenario.owner((int)committed).equals(networkPlayer) || checked!=committed || pump.getAcceptedSequence()!=committed) { return; }
        Command command = scenario.command((int)committed, session(),adapter);
        if (command.getPlayerId().equals(networkPlayer)) {
            peer.send(WireMessage.command(command)); proposed = committed + 1;
        }
    }

    private void checkGenerated(long sequence) {
        int n = (int)sequence;
        int[] hp = scenario.overflow() ? new int[]{100,100,92,92,88,84,84,84,84} : new int[]{100,100,92,92,88,84,80,80,80};
        int[] ae = scenario.overflow() ? new int[]{2,2,1,1,1,1,0,0,3} : new int[]{2,2,1,1,1,1,1,0,0};
        int[] be = scenario.overflow() ? new int[]{3,2,2,1,1,1,1,1,3} : new int[]{3,2,2,1,1,1,1,1,0};
        require(adapter.enemyHealth() == hp[n-1], "Strength and Shiv damage at " + n);
        require(adapter.energy("A") == ae[n-1] && adapter.energy("B") == be[n-1], "Independent energy at " + n);
        require(adapter.powerAmount("A","Strength") == 2 && adapter.powerAmount("B","Strength") == 0,
                "Strength belongs to A only");
        require(adapter.powerAmount("A","Dexterity") == 0 && adapter.powerAmount("B","Dexterity") == (n>=2 ? 2 : 0),
                "Dexterity belongs to B only");
        require(adapter.block("A") == (scenario.overflow() ? (n==7 || n==8 ? 5 : 0) : (n>=8 ? 5 : 0))
                && adapter.block("B") == (!scenario.overflow() && n>=9 ? 7 : 0), "Dexterity affects owner block only");
        require(adapter.generatedCount("A") == 0 && adapter.generatedCount("B") == (n>=4 ? 3 : 0), "Generated owner IDs");
        require(adapter.exhaustCount("A") == 0 && adapter.exhaustCount("B") == (n>=5 ? Math.min(scenario.overflow() ? 2 : 3,n-4) : 0), "Shivs exhaust exactly once");
        if (n==4) {
            for (int i=1;i<=(scenario.overflow() ? 2 : 3);i++) {
                require(adapter.handIds("B").contains("B/generated/4/"+i), "Stable generated ID");
            }
            if (scenario.overflow()) {
                require(adapter.handCount("B")==10 && adapter.discarded("B","B/generated/4/3"), "Full hand sends third Shiv to discard");
            }
        }
        if (scenario.overflow() && n==9) {
            require(adapter.round()==2 && adapter.handCount("A")==2 && adapter.handCount("B")==2, "Generated cards survive original shuffle and draw");
            require(adapter.health("A")==80 && adapter.health("B")==70, "Enemy damage uses A block");
        }
    }

    private void checkPoison(long sequence) {
        int n=(int)sequence;
        boolean kill="poison-kill".equals(scenario.name);
        int[] hp=kill ? new int[]{5,5,5,5,0,0,0,0,0} : new int[]{92,92,92,92,87,87,83,83,80};
        require(adapter.enemyHealth()==hp[n-1], "Poison deals unamplified HP loss before enemy action at " + n);
        int poison=n<2 ? 0 : n<5 ? 5 : kill || n<7 ? 4 : n<9 ? 3 : 2;
        require(adapter.poisonAmount()==poison, "Poison ticks exactly once per shared enemy turn");
        require(adapter.powerAmount("A","Poison")==0 && adapter.powerAmount("B","Poison")==0, "Poison affects enemy only");
        require(adapter.poisonKills()==(kill && n>=5 ? 1 : 0), "Poison kill counter is isolated and stable");
        require(adapter.won()==(kill && n>=5), "Poison victory boundary");
        require(adapter.round()==(kill || n<5 ? 1 : n<7 ? 2 : n<9 ? 3 : 4), "Correct shared round");
        if (kill && n>=5) {
            require(adapter.health("A")==80 && adapter.health("B")==70 && adapter.block("A")==5,
                    "Enemy killed by poison never takes its queued attack");
            require(adapter.energy("A")==0 && adapter.energy("B")==2, "Late commands after poison victory are cancelled");
        }
    }

    private void checkTargets(long sequence) {
        int n=(int)sequence;
        require(adapter.enemyHealth("enemy/0")== (n<3 ? 2 : 0), "Left enemy receives only selected attacks");
        require(adapter.enemyHealth("enemy/1")== (n<2 ? 100 : n<5 ? 94 : 88), "Right enemy receives only selected attacks");
        require(!adapter.won(), "One defeated monster does not end a two-enemy battle");
        require(adapter.lastOutcome().equals(n==4 ? "CANCELLED_TARGET_GONE" : "APPLIED"), "Stale target cancellation outcome");
        require(adapter.energy("A")== (n<5 ? 1 : n<8 ? 0 : 3), "Cancelled attack retains energy");
        if (n==4) { require(adapter.handIds("A").contains("A/strike"), "Cancelled attack retains card"); }
        if (n>=8) {
            require(adapter.round()==2 && adapter.health("A")==80 && adapter.health("B")==70,
                    "Defeated enemy skips turn; survivor attacks protected B");
            require(adapter.lastEnemyTarget().equals("B") && adapter.lastEnemyBlockLoss()==3, "Survivor targets stable owner");
        }
    }

    private void checkDeath(long sequence) {
        int n=(int)sequence;
        boolean loss="defeat".equals(scenario.name), rescue="fallen".equals(scenario.name);
        require(adapter.health("A")== (n<2 ? 2 : rescue && n>=4 ? 1 : 0), "Fallen player health and one-HP rescue");
        require(adapter.alive("A")== (n<2 || rescue && n>=4), "Original death flag and rescue");
        require(adapter.defeated()==(loss && n>=2), "Only all-player death ends in defeat");
        require(adapter.won()==(rescue && n>=4), "Survivor can finish battle");
        require(adapter.revivedCount()==(rescue && n>=4 ? 1 : 0), "Revive exactly once before victory");
        if (loss) {
            require(adapter.health("B")== (n<2 ? 2 : 0), "Second enemy defeats remaining teammate");
            if (n>=3) { require(adapter.lastOutcome().equals("CANCELLED_BATTLE_FINISHED"), "Defeat cancels late intents"); }
        } else if (rescue) {
            require(adapter.health("B")==70 && adapter.enemyHealth()==(n<4 ? 6 : 0), "Survivor state isolated from teammate death");
            if (n==3) { require(adapter.lastOutcome().equals("CANCELLED_PLAYER_DEAD"), "Fallen player cannot act"); }
            if (n==2) { require(adapter.handCount("A")==0, "Fallen player skips draw"); }
        } else {
            require(adapter.health("B")== (n<6 ? 70 : 67), "Enemy retargets living teammate");
            require(adapter.round()==(n<2 ? 1 : (n/2)+1), "Survivor alone advances shared rounds");
            if (n>=4) { require(adapter.lastEnemyTarget().equals("B"), "Never target fallen teammate"); }
            if (n>=3 && n%2==1) { require(adapter.lastOutcome().equals("CANCELLED_PLAYER_DEAD"), "Dead input is cancelled"); }
        }
    }

    private void checkParty(long sequence) {
        int n=(int)sequence, count=scenario.players(), boundary=scenario.choice() ? 9 : count*2;
        require(adapter.playerCount()==count, "Independent player roster");
        for (int i=0;i<count;i++) {
            String owner=String.valueOf((char)('A'+i));
            int expectedEnergy=n<i+1 ? 3 : n<boundary ? (scenario.choice() && i==3 && n>=5 ? 1 : 2)
                    : !scenario.choice() && (count==3 && n>=7+i || count==4 && n==9 && i==3) ? 2 : 3;
            require(adapter.energy(owner)==expectedEnergy, "Independent energy for " + owner);
            require(adapter.block(owner)==(n>=i+1 && n<boundary ? (scenario.choice() && i==3 && n>=5 ? 13 : 5) : 0), "Independent block for " + owner);
            require(adapter.health(owner)==(i%2==0 ? 80 : 70), "Shared enemy did not bypass owner block");
        }
        require(adapter.round()==(n<boundary ? 1 : 2), "Round waits for every participant");
        int hits=scenario.choice() ? 0 : count==3 ? Math.max(0,n-6) : n==9 ? 1 : 0;
        if (scenario.choice() && n==5) {
            require(adapter.discarded("D","D/strike") && adapter.handCount("D")==1, "Fourth player owns the discard selection");
            require(!replayFile.isEmpty() || choiceFrames >= (peer==null || scenario.choiceOwner().equals(networkPlayer) ? 4 : 1),
                    "All four replicas observe D selection waiting point");
        }
        require(adapter.enemyHealth()==100-hits*6, "All participants share one enemy state");
    }

    private void checkStarter(long sequence) {
        int n=(int)sequence;
        require(adapter.deckCount("A")==10 && adapter.deckCount("B")==12,"Native starter deck sizes");
        adapter.verifyStarterDeck("A"); adapter.verifyStarterDeck("B");
        require(adapter.monsterPreparations()==1,"Shared monsters prepare exactly once");
        if(n==1){
            require(adapter.handCount("A")==5 && adapter.handCount("B")==7,"Native opening draw and Snake Ring owner");
            require(adapter.energy("A")==3 && adapter.energy("B")==3,"Opening energy only once");
        }
        if("starter-victory".equals(scenario.name)){
            require(adapter.health("A")== (n<3 ? 2 : n==3 ? 0 : 7),"Revive precedes Burning Blood six-HP victory heal");
            require(adapter.health("B")==70,"Starting relic heal is owner scoped");
            require(adapter.won()==(n>=4) && adapter.revivedCount()==(n>=4 ? 1 : 0),"Starter victory lifecycle exactly once");
            if(n>=5){require("CANCELLED_BATTLE_FINISHED".equals(adapter.lastOutcome()),"Late intents cannot repeat victory relics");}
        }else{
            require(adapter.round()==1+(n-1)/2,"Native starter shared rounds");
            require(adapter.handCount("A")== (n%2==0 ? 0 : 5),"Ironclad native five-card hand");
            require(adapter.handCount("B")== (n<3 ? 7 : 5),"Snake Ring draws only on battle start");
            require(adapter.health("A")== (n<3 ? 80 : n<7 ? 77 : 74) && adapter.health("B")==70,"Original enemy turns during starter shuffle");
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
        result.put("runtimeSha256", System.getProperty("spirecoop.runtimeHash"));
        result.put("status", failure == null ? "passed" : "failed");
        result.put("scope", VanillaCombatAdapter.SCOPE);
        result.put("fixture", scenario.name);
        result.put("playerCount", adapter==null ? 0 : adapter.playerCount());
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
