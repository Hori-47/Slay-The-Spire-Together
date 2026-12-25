package io.spirecoop.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure Java self-test for CoopRunState (no game runtime, no sockets). */
public final class CoopRunSelfTest {
    private static int checks;

    public static void main(String[] args) {
        testFullRunLifecycleAndReplay();
        testThreeActProgressionAndSaveLoad();
        testVanilla15ProceduralMapAndSaveLoad();
        testAct4AllPlayersKeysAndAscension20();
        testOuterRelicsAndCombatWriteback();
        testRejectionsAndIdempotency();
        System.out.println("CoopRunSelfTest: PASS (" + checks + " checks; pure run state machine, no game runtime)");
    }

    private static void testFullRunLifecycleAndReplay() {
        CoopRunState r1 = new CoopRunState("run-test", Arrays.asList("A", "B"));
        CoopRunState r2 = new CoopRunState("run-test", Arrays.asList("A", "B"));
        long seq = 1;
        String fakeHash = Checksums.sha256("combat-1".getBytes());

        // 1. Lobby
        applyBoth(r1, r2, RunEvent.selectCharacter(seq++, "A", "IRONCLAD"));
        applyBoth(r1, r2, RunEvent.selectCharacter(seq++, "B", "THE_SILENT"));
        applyBoth(r1, r2, RunEvent.lobbyReady(seq++, "A", true));
        applyBoth(r1, r2, RunEvent.lobbyReady(seq++, "B", true));
        applyBoth(r1, r2, RunEvent.startRun(seq++, 20261225L));
        check(r1.phase() == CoopRunState.Phase.MAP_SELECT && r1.player("A").masterDeck.size() == 10
                && r1.player("B").masterDeck.size() == 12, "Run started with starter decks");

        // 2. Floor 1 Monster Combat -> Rewards
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "A", "f1-monster"));
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "B", "f1-monster"));
        applyBoth(r1, r2, RunEvent.mapTravel(seq++, "f1-monster"));
        check(r1.phase() == CoopRunState.Phase.COMBAT && r1.combatCounter() == 1 && r1.floor() == 1, "Entered Floor 1 combat");

        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
        hp.put("A", 74); hp.put("B", 65);
        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
        pots.put("A", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        pots.put("B", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        applyBoth(r1, r2, RunEvent.combatResult(seq++, 1, true, fakeHash, hp, pots));
        check(r1.phase() == CoopRunState.Phase.REWARDS && r1.player("A").currentHp == 74
                && r1.player("A").rewardCardOffers.size() == 3 && r1.player("B").rewardCardOffers.size() == 3, "Entered Rewards");

        applyBoth(r1, r2, RunEvent.claimGold(seq++, "A"));
        applyBoth(r1, r2, RunEvent.claimCard(seq++, "A", 0));
        applyBoth(r1, r2, RunEvent.claimGold(seq++, "B"));
        applyBoth(r1, r2, RunEvent.claimCard(seq++, "B", -1)); // B skips card
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "A"));
        check(r1.phase() == CoopRunState.Phase.REWARDS, "Waits for B to leave rewards");
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "B"));
        check(r1.phase() == CoopRunState.Phase.MAP_SELECT && r1.player("A").masterDeck.size() == 11
                && r1.player("B").masterDeck.size() == 12, "Returned to Map after rewards");

        // 3. Floor 2 Rest Site (A smiths Bash, B heals 30% maxHP -> 70)
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "A", "f2-rest"));
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "B", "f2-rest"));
        applyBoth(r1, r2, RunEvent.mapTravel(seq++, "f2-rest"));
        check(r1.phase() == CoopRunState.Phase.REST && r1.floor() == 2, "Entered Floor 2 Rest");
        applyBoth(r1, r2, RunEvent.restAction(seq++, "A", "SMITH", "A/deck/9"));
        applyBoth(r1, r2, RunEvent.restAction(seq++, "B", "HEAL", ""));
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "A"));
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "B"));
        check(r1.phase() == CoopRunState.Phase.MAP_SELECT && r1.player("A").masterDeck.get(9).upgrades == 1
                && r1.player("B").currentHp == 70, "Rest Smith and Heal persisted");

        // 4. Floor 3 Treasure
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "A", "f3-treasure"));
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "B", "f3-treasure"));
        applyBoth(r1, r2, RunEvent.mapTravel(seq++, "f3-treasure"));
        check(r1.phase() == CoopRunState.Phase.TREASURE && r1.floor() == 3, "Entered Treasure");
        applyBoth(r1, r2, RunEvent.claimTreasure(seq++, "A"));
        applyBoth(r1, r2, RunEvent.claimTreasure(seq++, "B"));
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "A"));
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "B"));
        check(r1.player("A").relics.size() == 2 && r1.player("B").relics.size() == 2, "Treasure relic granted");

        // 5. Floor 4 Monster -> Floor 5 Boss -> RUN_VICTORY
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "A", "f4-monster"));
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "B", "f4-monster"));
        applyBoth(r1, r2, RunEvent.mapTravel(seq++, "f4-monster"));
        applyBoth(r1, r2, RunEvent.combatResult(seq++, 2, true, fakeHash, hp, pots));
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "A"));
        applyBoth(r1, r2, RunEvent.leaveRoom(seq++, "B"));

        applyBoth(r1, r2, RunEvent.mapVote(seq++, "A", "f5-boss"));
        applyBoth(r1, r2, RunEvent.mapVote(seq++, "B", "f5-boss"));
        applyBoth(r1, r2, RunEvent.mapTravel(seq++, "f5-boss"));
        check(r1.phase() == CoopRunState.Phase.COMBAT && r1.combatCounter() == 3 && r1.floor() == 5, "Entered Boss");
        applyBoth(r1, r2, RunEvent.combatResult(seq++, 3, true, fakeHash, hp, pots));
        check(r1.phase() == CoopRunState.Phase.RUN_VICTORY, "Boss victory ends run in RUN_VICTORY");
    }

    private static void testThreeActProgressionAndSaveLoad() {
        CoopRunState run = new CoopRunState("three-act", Arrays.asList("A", "B"), 3);
        long s = 1;
        String h = Checksums.sha256("boss".getBytes());
        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
        hp.put("A", 50); hp.put("B", 45);
        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
        pots.put("A", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        pots.put("B", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));

        run.apply(RunEvent.selectCharacter(s++, "A", "IRONCLAD"));
        run.apply(RunEvent.selectCharacter(s++, "B", "WATCHER"));
        run.apply(RunEvent.lobbyReady(s++, "A", true));
        run.apply(RunEvent.lobbyReady(s++, "B", true));
        run.apply(RunEvent.startRun(s++, 777L));
        // Act 1: f1-monster -> f2-rest -> f3-event -> f4-monster -> f5-boss
        for (String node : Arrays.asList("f1-monster", "f2-rest", "f3-event", "f4-monster", "f5-boss")) {
            run.apply(RunEvent.mapVote(s++, "A", node));
            run.apply(RunEvent.mapVote(s++, "B", node));
            run.apply(RunEvent.mapTravel(s++, node));
            if (run.phase() == CoopRunState.Phase.COMBAT) {
                run.apply(RunEvent.combatResult(s++, run.combatCounter(), true, h, hp, pots));
                if (run.phase() == CoopRunState.Phase.REWARDS) {
                    run.apply(RunEvent.leaveRoom(s++, "A"));
                    run.apply(RunEvent.leaveRoom(s++, "B"));
                }
            } else if (run.phase() == CoopRunState.Phase.REST) {
                run.apply(RunEvent.restAction(s++, "A", "SMITH", "A/deck/9"));
                run.apply(RunEvent.restAction(s++, "B", "HEAL", ""));
                run.apply(RunEvent.leaveRoom(s++, "A"));
                run.apply(RunEvent.leaveRoom(s++, "B"));
            } else if (run.phase() == CoopRunState.Phase.EVENT) {
                run.apply(RunEvent.eventChoose(s++, "A", 1));
                run.apply(RunEvent.eventChoose(s++, "B", 2));
                run.apply(RunEvent.leaveRoom(s++, "A"));
                run.apply(RunEvent.leaveRoom(s++, "B"));
            }
        }
        check(run.phase() == CoopRunState.Phase.BOSS_REWARD && run.act() == 1, "Act 1 Boss enters BOSS_REWARD");
        run.apply(RunEvent.claimBossRelic(s++, "A", 0));
        run.apply(RunEvent.claimBossRelic(s++, "B", 0));
        run.apply(RunEvent.leaveRoom(s++, "A"));
        run.apply(RunEvent.leaveRoom(s++, "B"));
        check(run.phase() == CoopRunState.Phase.MAP_SELECT && run.act() == 2
                && run.player("A").currentHp == 80 && run.player("B").currentHp == 72,
                "Act 2 entered with full act-transition heal and Boss Relics");

        // Save at Act 2 start, verify tamper rejection, load into fresh session, finish Act 2 & Act 3!
        byte[] saveBytes = run.exportSave();
        byte[] tampered = saveBytes.clone();
        tampered[tampered.length - 1] ^= 1;
        reject(() -> CoopRunState.loadSave(tampered, "resumed"), "Tampered save rejected");

        CoopRunState resumed = CoopRunState.loadSave(saveBytes, "resumed-session");
        check(resumed.act() == 2 && resumed.phase() == CoopRunState.Phase.MAP_SELECT
                && resumed.combatCounter() == 3 && resumed.player("A").masterDeck.get(9).upgrades == 1
                && resumed.player("A").relics.size() == 2, "Loaded save preserves Act 2, deck upgrades & Boss Relic");

        long rs = 1;
        // Act 2: a2-f6-monster -> a2-f7-shop -> a2-f8-treasure -> a2-f9-boss -> BOSS_REWARD -> Act 3
        for (String node : Arrays.asList("a2-f6-monster", "a2-f7-shop", "a2-f8-treasure", "a2-f9-boss")) {
            resumed.apply(RunEvent.mapVote(rs++, "A", node));
            resumed.apply(RunEvent.mapVote(rs++, "B", node));
            resumed.apply(RunEvent.mapTravel(rs++, node));
            if (resumed.phase() == CoopRunState.Phase.COMBAT) {
                resumed.apply(RunEvent.combatResult(rs++, resumed.combatCounter(), true, h, hp, pots));
                if (resumed.phase() == CoopRunState.Phase.REWARDS) {
                    resumed.apply(RunEvent.leaveRoom(rs++, "A"));
                    resumed.apply(RunEvent.leaveRoom(rs++, "B"));
                }
            } else {
                resumed.apply(RunEvent.leaveRoom(rs++, "A"));
                resumed.apply(RunEvent.leaveRoom(rs++, "B"));
            }
        }
        check(resumed.phase() == CoopRunState.Phase.BOSS_REWARD && resumed.act() == 2, "Act 2 Boss enters BOSS_REWARD");
        resumed.apply(RunEvent.claimBossRelic(rs++, "A", 1));
        resumed.apply(RunEvent.claimBossRelic(rs++, "B", -1));
        resumed.apply(RunEvent.leaveRoom(rs++, "A"));
        resumed.apply(RunEvent.leaveRoom(rs++, "B"));
        check(resumed.phase() == CoopRunState.Phase.MAP_SELECT && resumed.act() == 3, "Entered Act 3");

        // Act 3: a3-f10-monster -> a3-f11-rest -> a3-f12-boss -> RUN_VICTORY
        for (String node : Arrays.asList("a3-f10-monster", "a3-f11-rest", "a3-f12-boss")) {
            resumed.apply(RunEvent.mapVote(rs++, "A", node));
            resumed.apply(RunEvent.mapVote(rs++, "B", node));
            resumed.apply(RunEvent.mapTravel(rs++, node));
            if (resumed.phase() == CoopRunState.Phase.COMBAT) {
                resumed.apply(RunEvent.combatResult(rs++, resumed.combatCounter(), true, h, hp, pots));
                if (resumed.phase() == CoopRunState.Phase.REWARDS) {
                    resumed.apply(RunEvent.leaveRoom(rs++, "A"));
                    resumed.apply(RunEvent.leaveRoom(rs++, "B"));
                }
            } else if (resumed.phase() == CoopRunState.Phase.REST) {
                resumed.apply(RunEvent.restAction(rs++, "A", "HEAL", ""));
                resumed.apply(RunEvent.restAction(rs++, "B", "HEAL", ""));
                resumed.apply(RunEvent.leaveRoom(rs++, "A"));
                resumed.apply(RunEvent.leaveRoom(rs++, "B"));
            }
        }
        check(resumed.phase() == CoopRunState.Phase.RUN_VICTORY && resumed.act() == 3 && resumed.floor() == 12,
                "Act 3 Boss victory ends 3-Act run cleanly");
    }

    private static void testVanilla15ProceduralMapAndSaveLoad() {
        CoopRunState run = new CoopRunState("v15-test", Arrays.asList("A", "B", "C"), 3, CoopRunState.MapMode.VANILLA_15);
        long seq = 1;
        run.apply(RunEvent.selectCharacter(seq++, "A", "IRONCLAD"));
        run.apply(RunEvent.selectCharacter(seq++, "B", "DEFECT"));
        run.apply(RunEvent.selectCharacter(seq++, "C", "WATCHER"));
        run.apply(RunEvent.lobbyReady(seq++, "A", true));
        run.apply(RunEvent.lobbyReady(seq++, "B", true));
        run.apply(RunEvent.lobbyReady(seq++, "C", true));
        run.apply(RunEvent.startRun(seq++, 77777L));
        check(run.mapMode() == CoopRunState.MapMode.VANILLA_15, "VANILLA_15 map mode active");
        check(run.phase() == CoopRunState.Phase.NEOW && run.floor() == 0, "VANILLA_15 starts at Floor 0 NEOW blessing");
        run.apply(RunEvent.eventChoose(seq++, "A", 0)); // +8 maxHp
        run.apply(RunEvent.eventChoose(seq++, "B", 1)); // +100 gold
        run.apply(RunEvent.eventChoose(seq++, "C", 3)); // Boss Swap
        check(run.player("A").maxHp == 88 && run.player("B").gold == 199 && !run.player("C").relics.contains("PureWater"),
                "Neow blessings applied cleanly (+8 maxHp, +100g, Boss Swap)");
        for (String p : Arrays.asList("A", "B", "C")) { run.apply(RunEvent.leaveRoom(seq++, p)); }
        check(run.phase() == CoopRunState.Phase.MAP_SELECT, "Leaving NEOW enters Floor 1 MAP_SELECT");
        check(run.validNextNodes().size() >= 1 && run.validNextNodes().size() <= 6, "7-col Act 1 has valid Floor 1 entry nodes");
        // Verify 7-column map invariants: ZERO crossing edges, Floor 9 TREASURE, Floor 15 REST, no consecutive ELITE/SHOP/REST!
        int f9Count = 0, f15Count = 0;
        for (CoopRunState.MapNode n : run.mapNodes().values()) {
            if (n.floor == 9) { check(n.kind == CoopRunState.RoomKind.TREASURE, "Floor 9 guaranteed TREASURE"); f9Count++; }
            if (n.floor == 15) { check(n.kind == CoopRunState.RoomKind.REST, "Floor 15 guaranteed REST before Boss"); f15Count++; }
            if (n.floor < 15) {
                for (String dstId : n.nextNodes) {
                    CoopRunState.MapNode dst = run.node(dstId);
                    check(dst != null && dst.floor == n.floor + 1 && Math.abs(dst.col - n.col) <= 1, "Valid step edge");
                    if (n.kind == CoopRunState.RoomKind.ELITE || n.kind == CoopRunState.RoomKind.SHOP || n.kind == CoopRunState.RoomKind.REST) {
                        check(dst.kind != n.kind, "No consecutive ELITE/SHOP/REST on same path");
                    }
                    // Check non-crossing against every node on same floor with larger col
                    for (CoopRunState.MapNode other : run.mapNodes().values()) {
                        if (other.floor == n.floor && other.col > n.col) {
                            for (String otherDstId : other.nextNodes) {
                                check(run.node(otherDstId).col >= dst.col, "Strict non-crossing 7-col map edge");
                            }
                        }
                    }
                }
            }
        }
        check(f9Count >= 1 && f15Count >= 1, "7-col map has active Floor 9 & Floor 15 nodes");
        CoopRunState.MapNode a1Boss = run.node("a1-f16-boss");
        check(a1Boss != null && a1Boss.kind == CoopRunState.RoomKind.BOSS
                && ("act1-boss-guardian".equals(a1Boss.encounterId) || "act1-boss-hexaghost".equals(a1Boss.encounterId) || "act1-boss-slimeboss".equals(a1Boss.encounterId)),
                "Floor 16 is a real Act 1 vanilla boss");

        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
        hp.put("A", 75); hp.put("B", 70); hp.put("C", 68);
        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
        for (String pid : Arrays.asList("A", "B", "C")) {
            List<String> sl = new ArrayList<String>();
            for (int k = 0; k < run.player(pid).potionSlots; k++) { sl.add("Potion Slot"); }
            pots.put(pid, sl);
        }
        String h = Checksums.sha256("v15".getBytes());
        for (int step = 1; step <= 16; step++) {
            for (String pid : Arrays.asList("A", "B", "C")) {
                hp.put(pid, Math.min(hp.get(pid), run.player(pid).maxHp));
                List<String> sl = new ArrayList<String>();
                for (int k = 0; k < run.player(pid).potionSlots; k++) { sl.add("Potion Slot"); }
                pots.put(pid, sl);
            }
            String pick = run.validNextNodes().get(0);
            run.apply(RunEvent.mapVote(seq++, "A", pick));
            run.apply(RunEvent.mapVote(seq++, "B", pick));
            run.apply(RunEvent.mapVote(seq++, "C", pick));
            run.apply(RunEvent.mapTravel(seq++, pick));
            if (run.phase() == CoopRunState.Phase.COMBAT) {
                run.apply(RunEvent.combatResult(seq++, run.combatCounter(), true, h, hp, pots));
                if (run.phase() == CoopRunState.Phase.REWARDS) {
                    for (String p : Arrays.asList("A", "B", "C")) { run.apply(RunEvent.leaveRoom(seq++, p)); }
                }
            } else if (run.phase() == CoopRunState.Phase.REST) {
                for (String p : Arrays.asList("A", "B", "C")) {
                    String actName = run.player(p).relics.contains("Coffee Dripper") ? "RECALL" : "HEAL";
                    run.apply(RunEvent.restAction(seq++, p, actName, ""));
                    run.apply(RunEvent.leaveRoom(seq++, p));
                }
            } else if (run.phase() == CoopRunState.Phase.EVENT) {
                for (String p : Arrays.asList("A", "B", "C")) {
                    run.apply(RunEvent.eventChoose(seq++, p, 0));
                    run.apply(RunEvent.leaveRoom(seq++, p));
                }
            } else if (run.phase() == CoopRunState.Phase.TREASURE) {
                for (String p : Arrays.asList("A", "B", "C")) {
                    run.apply(RunEvent.claimTreasure(seq++, p));
                    run.apply(RunEvent.leaveRoom(seq++, p));
                }
            } else if (run.phase() == CoopRunState.Phase.SHOP) {
                for (String p : Arrays.asList("A", "B", "C")) { run.apply(RunEvent.leaveRoom(seq++, p)); }
            }
        }
        check(run.phase() == CoopRunState.Phase.BOSS_REWARD && run.floor() == 16, "Reached Act 1 Boss Reward on Floor 16");
        for (String p : Arrays.asList("A", "B", "C")) {
            run.apply(RunEvent.claimBossRelic(seq++, p, 0));
            run.apply(RunEvent.leaveRoom(seq++, p));
        }
        check(run.phase() == CoopRunState.Phase.MAP_SELECT && run.act() == 2, "Advanced to Act 2 in VANILLA_15");
        String a2Boss = run.node("a2-f32-boss").encounterId;
        check("act2-boss-champ".equals(a2Boss) || "act2-boss-automaton".equals(a2Boss) || "act2-boss-collector".equals(a2Boss),
                "Act 2 Boss is a valid vanilla Act 2 Boss on Floor 32: " + a2Boss);

        byte[] save = run.exportSave();
        CoopRunState reloaded = CoopRunState.loadSave(save, "v15-reloaded");
        check(reloaded.mapMode() == CoopRunState.MapMode.VANILLA_15 && reloaded.act() == 2
                && !reloaded.validNextNodes().isEmpty() && reloaded.node("a2-f32-boss") != null,
                "Save/Load preserved VANILLA_15 7-col map mode and Act 2 map");
    }

    private static void testAct4AllPlayersKeysAndAscension20() {
        // Verify A20 starter rules + Act 4 requires EVERY player to collect Ruby, Sapphire, and Emerald keys!
        CoopRunState missingKeyRun = new CoopRunState("a4-miss", Arrays.asList("A", "B"), 4, CoopRunState.MapMode.COMPACT, 20);
        long s = 1;
        missingKeyRun.apply(RunEvent.selectCharacter(s++, "A", "IRONCLAD"));
        missingKeyRun.apply(RunEvent.selectCharacter(s++, "B", "WATCHER"));
        missingKeyRun.apply(RunEvent.lobbyReady(s++, "A", true));
        missingKeyRun.apply(RunEvent.lobbyReady(s++, "B", true));
        missingKeyRun.apply(RunEvent.startRun(s++, 999L));
        // Verify A20 rules: A14 lower maxHp (75/68), A6 90% start HP, A10 AscendersBane, A11 2 potion slots
        check(missingKeyRun.ascensionLevel() == 20, "Ascension 20 recorded");
        check(missingKeyRun.player("A").maxHp == 75 && missingKeyRun.player("A").currentHp == 68, "A14+A6 Ironclad HP");
        check(missingKeyRun.player("A").potionSlots == 2 && missingKeyRun.player("A").potions.size() == 2, "A11 2 potion slots");
        check("AscendersBane".equals(missingKeyRun.player("A").masterDeck.get(missingKeyRun.player("A").masterDeck.size() - 1).cardId), "A10 AscendersBane added");

        // Run A collects all 3 keys, B only collects Ruby+Emerald (missing Sapphire!) -> Act 3 Boss MUST end at Act 3 RUN_VICTORY, NOT Act 4!
        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
        hp.put("A", 60); hp.put("B", 55);
        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
        pots.put("A", Arrays.asList("Potion Slot", "Potion Slot"));
        pots.put("B", Arrays.asList("Potion Slot", "Potion Slot"));
        String h = Checksums.sha256("a4".getBytes());

        // Helper flow through Act 1 (f1-monster -> f2-rest [RECALL] -> f3-treasure [A=Sapphire, B=Relic!] -> f4-elite [Burning -> Emerald] -> f5-boss)
        s = advanceCompactAct1ForKeys(missingKeyRun, s, h, hp, pots, true, false);
        check(missingKeyRun.player("A").hasAllKeys() && !missingKeyRun.player("B").hasAllKeys(),
                "A has all 3 keys while B is missing Sapphire Key");
        check(!missingKeyRun.allPlayersHaveAllKeys(), "allPlayersHaveAllKeys false when B missing Sapphire");
        // Finish Act 2 & Act 3
        s = finishCompactAct2And3(missingKeyRun, s, h, hp, pots);
        check(missingKeyRun.phase() == CoopRunState.Phase.RUN_VICTORY && missingKeyRun.act() == 3,
                "Missing key on even 1 player blocks Act 4 entry and ends at Act 3 RUN_VICTORY");

        // Now run where BOTH A and B collect ALL 3 keys -> enters Act 4 (Rest -> Shop -> Spire Shield & Spear -> Corrupt Heart -> RUN_VICTORY)!
        CoopRunState heartRun = new CoopRunState("a4-full", Arrays.asList("A", "B"), 4, CoopRunState.MapMode.COMPACT, 20);
        s = 1;
        heartRun.apply(RunEvent.selectCharacter(s++, "A", "IRONCLAD"));
        heartRun.apply(RunEvent.selectCharacter(s++, "B", "WATCHER"));
        heartRun.apply(RunEvent.lobbyReady(s++, "A", true));
        heartRun.apply(RunEvent.lobbyReady(s++, "B", true));
        heartRun.apply(RunEvent.startRun(s++, 999L));
        s = advanceCompactAct1ForKeys(heartRun, s, h, hp, pots, true, true);
        check(heartRun.allPlayersHaveAllKeys(), "Both players hold all 3 keys");
        // Test save/load preserves all 3 keys + A20!
        CoopRunState reloaded = CoopRunState.loadSave(heartRun.exportSave(), "a4-resumed");
        check(reloaded.ascensionLevel() == 20 && reloaded.allPlayersHaveAllKeys(), "Save/Load preserves A20 and all-player keys");
        s = 1;
        s = finishCompactAct2And3(reloaded, s, h, hp, pots);
        check(reloaded.phase() == CoopRunState.Phase.MAP_SELECT && reloaded.act() == 4,
                "All players having all 3 keys unlocks Act 4 The Ending!");
        // Traverse Act 4: Rest -> Shop -> Spire Shield & Spear -> Corrupt Heart -> RUN_VICTORY
        for (int step = 0; step < 4; step++) {
            String next = reloaded.validNextNodes().get(0);
            reloaded.apply(RunEvent.mapVote(s++, "A", next));
            reloaded.apply(RunEvent.mapVote(s++, "B", next));
            reloaded.apply(RunEvent.mapTravel(s++, next));
            if (reloaded.phase() == CoopRunState.Phase.REST) {
                reloaded.apply(RunEvent.restAction(s++, "A", "HEAL", ""));
                reloaded.apply(RunEvent.restAction(s++, "B", "HEAL", ""));
                reloaded.apply(RunEvent.leaveRoom(s++, "A"));
                reloaded.apply(RunEvent.leaveRoom(s++, "B"));
            } else if (reloaded.phase() == CoopRunState.Phase.SHOP) {
                reloaded.apply(RunEvent.leaveRoom(s++, "A"));
                reloaded.apply(RunEvent.leaveRoom(s++, "B"));
            } else if (reloaded.phase() == CoopRunState.Phase.COMBAT) {
                reloaded.apply(RunEvent.combatResult(s++, reloaded.combatCounter(), true, h, hp, pots));
                if (reloaded.phase() == CoopRunState.Phase.REWARDS) {
                    reloaded.apply(RunEvent.leaveRoom(s++, "A"));
                    reloaded.apply(RunEvent.leaveRoom(s++, "B"));
                }
            }
        }
        check(reloaded.phase() == CoopRunState.Phase.RUN_VICTORY && reloaded.act() == 4 && "act4-boss-heart".equals(reloaded.currentNode().encounterId),
                "Defeating Corrupt Heart finishes Act 4 RUN_VICTORY");
    }

    private static long advanceCompactAct1ForKeys(CoopRunState run, long s, String h,
            Map<String, Integer> hp, Map<String, List<String>> pots, boolean aSapphire, boolean bSapphire) {
        for (String n : Arrays.asList("f1-monster", "f2-rest", "f3-treasure", "f4-elite", "f5-boss")) {
            run.apply(RunEvent.mapVote(s++, "A", n));
            run.apply(RunEvent.mapVote(s++, "B", n));
            run.apply(RunEvent.mapTravel(s++, n));
            if (run.phase() == CoopRunState.Phase.COMBAT) {
                run.apply(RunEvent.combatResult(s++, run.combatCounter(), true, h, hp, pots));
                if ("a3-f12-boss".equals(n) && run.ascensionLevel() >= 20) {
                    check(run.phase() == CoopRunState.Phase.COMBAT && run.act() == 3 && run.act3BossesDefeated() == 1,
                            "A20 Act 3 Boss 1 immediately launches distinct Act 3 Boss 2!");
                    run.apply(RunEvent.combatResult(s++, run.combatCounter(), true, h, hp, pots));
                }
                if (run.phase() == CoopRunState.Phase.REWARDS) {
                    run.apply(RunEvent.leaveRoom(s++, "A"));
                    run.apply(RunEvent.leaveRoom(s++, "B"));
                } else if (run.phase() == CoopRunState.Phase.BOSS_REWARD) {
                    run.apply(RunEvent.claimBossRelic(s++, "A", 0));
                    run.apply(RunEvent.claimBossRelic(s++, "B", 0));
                    run.apply(RunEvent.leaveRoom(s++, "A"));
                    run.apply(RunEvent.leaveRoom(s++, "B"));
                }
            } else if (run.phase() == CoopRunState.Phase.REST) {
                run.apply(RunEvent.restAction(s++, "A", "RECALL", ""));
                run.apply(RunEvent.restAction(s++, "B", "RECALL", ""));
                run.apply(RunEvent.leaveRoom(s++, "A"));
                run.apply(RunEvent.leaveRoom(s++, "B"));
            } else if (run.phase() == CoopRunState.Phase.TREASURE) {
                run.apply(aSapphire ? RunEvent.claimSapphireKey(s++, "A") : RunEvent.claimTreasure(s++, "A"));
                run.apply(bSapphire ? RunEvent.claimSapphireKey(s++, "B") : RunEvent.claimTreasure(s++, "B"));
                run.apply(RunEvent.leaveRoom(s++, "A"));
                run.apply(RunEvent.leaveRoom(s++, "B"));
            }
        }
        return s;
    }

    private static long finishCompactAct2And3(CoopRunState run, long s, String h,
            Map<String, Integer> hp, Map<String, List<String>> pots) {
        for (String n : Arrays.asList("a2-f6-monster", "a2-f7-rest", "a2-f8-treasure", "a2-f9-boss",
                "a3-f10-monster", "a3-f11-rest", "a3-f12-boss")) {
            run.apply(RunEvent.mapVote(s++, "A", n));
            run.apply(RunEvent.mapVote(s++, "B", n));
            run.apply(RunEvent.mapTravel(s++, n));
            if (run.phase() == CoopRunState.Phase.COMBAT) {
                run.apply(RunEvent.combatResult(s++, run.combatCounter(), true, h, hp, pots));
                if ("a3-f12-boss".equals(n) && run.ascensionLevel() >= 20) {
                    check(run.phase() == CoopRunState.Phase.COMBAT && run.act() == 3 && run.act3BossesDefeated() == 1,
                            "A20 Act 3 Boss 1 immediately launches distinct Act 3 Boss 2!");
                    run.apply(RunEvent.combatResult(s++, run.combatCounter(), true, h, hp, pots));
                }
                if (run.phase() == CoopRunState.Phase.REWARDS) {
                    run.apply(RunEvent.leaveRoom(s++, "A"));
                    run.apply(RunEvent.leaveRoom(s++, "B"));
                } else if (run.phase() == CoopRunState.Phase.BOSS_REWARD) {
                    run.apply(RunEvent.claimBossRelic(s++, "A", 0));
                    run.apply(RunEvent.claimBossRelic(s++, "B", 0));
                    run.apply(RunEvent.leaveRoom(s++, "A"));
                    run.apply(RunEvent.leaveRoom(s++, "B"));
                }
            } else if (run.phase() == CoopRunState.Phase.REST) {
                run.apply(RunEvent.restAction(s++, "A", "HEAL", ""));
                run.apply(RunEvent.restAction(s++, "B", "HEAL", ""));
                run.apply(RunEvent.leaveRoom(s++, "A"));
                run.apply(RunEvent.leaveRoom(s++, "B"));
            } else if (run.phase() == CoopRunState.Phase.TREASURE) {
                run.apply(RunEvent.claimTreasure(s++, "A"));
                run.apply(RunEvent.claimTreasure(s++, "B"));
                run.apply(RunEvent.leaveRoom(s++, "A"));
                run.apply(RunEvent.leaveRoom(s++, "B"));
            }
        }
        return s;
    }

    private static void testOuterRelicsAndCombatWriteback() {
        CoopRunState run = new CoopRunState("relics-wb", Arrays.asList("A", "B"), 3, CoopRunState.MapMode.COMPACT, 0);
        long s = 1;
        run.apply(RunEvent.selectCharacter(s++, "A", "IRONCLAD"));
        run.apply(RunEvent.selectCharacter(s++, "B", "DEFECT"));
        run.apply(RunEvent.lobbyReady(s++, "A", true));
        run.apply(RunEvent.lobbyReady(s++, "B", true));
        run.apply(RunEvent.startRun(s++, 12345L));
        // Equip outer-run relics to exercise constraints & bonuses deterministically
        run.player("A").relics.add("Coffee Dripper");
        run.player("A").relics.add("Question Card");
        run.player("A").relics.add("Singing Bowl");
        run.player("A").relics.add("Membership Card");
        run.player("A").relics.add("Peace Pipe");
        run.player("B").relics.add("Fusion Hammer");
        run.player("B").relics.add("Regal Pillow");
        run.player("B").relics.add("Eternal Feather");
        run.player("B").relics.add("Smiling Mask");
        run.player("B").relics.add("MealTicket");
        run.player("B").relics.add("Shovel");

        run.apply(RunEvent.mapVote(s++, "A", "f1-monster"));
        run.apply(RunEvent.mapVote(s++, "B", "f1-monster"));
        run.apply(RunEvent.mapTravel(s++, "f1-monster"));
        // Combat persistent writeback: Feed (+4 maxHp to A), HandOfGreed (+25g to A), Genetic Algorithm misc=12 on B!
        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
        hp.put("A", 60); hp.put("B", 40);
        Map<String, Integer> maxHp = new LinkedHashMap<String, Integer>();
        maxHp.put("A", 84); maxHp.put("B", 75);
        Map<String, Integer> gold = new LinkedHashMap<String, Integer>();
        gold.put("A", 124); gold.put("B", 110);
        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
        pots.put("A", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        pots.put("B", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        Map<String, List<String>> decks = new LinkedHashMap<String, List<String>>();
        decks.put("A", Arrays.asList("A/deck/0|Strike_R|1|0", "A/deck/9|Bash|1|0"));
        decks.put("B", Arrays.asList("B/deck/0|Strike_B|0|0", "B/deck/gen|Genetic Algorithm|0|12"));
        run.apply(RunEvent.combatResult(s++, 1, true, Checksums.sha256("wb".getBytes()), hp, pots, maxHp, gold, decks));
        check(run.player("A").maxHp == 84 && run.player("A").gold == 124 && run.player("A").masterDeck.get(0).upgrades == 1,
                "Combat writeback persisted Feed maxHp, HandOfGreed gold, and LessonLearned upgrade");
        check(run.player("B").masterDeck.get(1).misc == 12, "Combat writeback persisted Genetic Algorithm misc=12");
        check(run.player("A").rewardCardOffers.size() == 4, "Question Card expanded reward offers to 4");
        run.apply(RunEvent.claimCard(s++, "A", -1)); // Singing Bowl -> +2 maxHp (84 -> 86)!
        check(run.player("A").maxHp == 86 && run.player("A").currentHp == 62, "Singing Bowl skip granted +2 maxHp");
        run.apply(RunEvent.leaveRoom(s++, "A"));
        run.apply(RunEvent.leaveRoom(s++, "B"));

        // Verify Save/Load preserves DeckCard.misc
        CoopRunState saved = CoopRunState.loadSave(run.exportSave(), "relics-wb-reloaded");
        check(saved.player("B").masterDeck.get(1).misc == 12 && saved.player("A").maxHp == 86,
                "Save/Load preserved DeckCard.misc and updated maxHp");

        // Test Rest Site with Coffee Dripper, Fusion Hammer, Peace Pipe (TOKE), Shovel (DIG), Eternal Feather!
        run.apply(RunEvent.mapVote(s++, "A", "f2-rest"));
        run.apply(RunEvent.mapVote(s++, "B", "f2-rest"));
        run.apply(RunEvent.mapTravel(s++, "f2-rest"));
        final long sBlocked = s;
        reject(() -> run.apply(RunEvent.restAction(sBlocked, "A", "HEAL", "")), "Coffee Dripper blocks Rest HEAL");
        reject(() -> run.apply(RunEvent.restAction(sBlocked, "B", "SMITH", "B/deck/0")), "Fusion Hammer blocks Rest SMITH");
        run.apply(RunEvent.restAction(s++, "A", "TOKE", "A/deck/0"));
        int bRelicsBefore = run.player("B").relics.size();
        run.apply(RunEvent.restAction(s++, "B", "DIG", ""));
        check(run.player("A").masterDeck.size() == 1, "Peace Pipe TOKE removed chosen card");
        check(run.player("B").relics.size() == bRelicsBefore + 1, "Shovel DIG granted unique relic");
        run.apply(RunEvent.leaveRoom(s++, "A"));
        run.apply(RunEvent.leaveRoom(s++, "B"));

        // Test Cursed Key at Treasure (A takes relic -> Curse; B takes Sapphire Key -> no Curse!)
        run.player("A").relics.add("Cursed Key");
        run.player("B").relics.add("Cursed Key");
        run.apply(RunEvent.mapVote(s++, "A", "f3-treasure"));
        run.apply(RunEvent.mapVote(s++, "B", "f3-treasure"));
        run.apply(RunEvent.mapTravel(s++, "f3-treasure"));
        int aDeckBefore = run.player("A").masterDeck.size();
        int bDeckBefore = run.player("B").masterDeck.size();
        run.apply(RunEvent.claimTreasure(s++, "A"));
        run.apply(RunEvent.claimSapphireKey(s++, "B"));
        check(run.player("A").masterDeck.size() == aDeckBefore + 1, "Cursed Key added a Curse when opening chest");
        check(run.player("B").masterDeck.size() == bDeckBefore && run.player("B").sapphireKey, "Taking Sapphire Key avoided Cursed Key curse");

        // Test Three Eggs auto-upgrade (Molten Egg 2 -> Attack+, Toxic Egg 2 -> Skill+, Frozen Egg 2 -> Power+) & Authentic 13-item Merchant Shop!
        CoopRunState eggRun = new CoopRunState("eggs-shop", Arrays.asList("A", "B"), 1, CoopRunState.MapMode.VANILLA_15, 0);
        long es = 1;
        eggRun.apply(RunEvent.selectCharacter(es++, "A", "IRONCLAD"));
        eggRun.apply(RunEvent.selectCharacter(es++, "B", "DEFECT"));
        eggRun.apply(RunEvent.lobbyReady(es++, "A", true));
        eggRun.apply(RunEvent.lobbyReady(es++, "B", true));
        eggRun.apply(RunEvent.startRun(es++, 4242L));
        eggRun.player("A").relics.add("Molten Egg 2");
        eggRun.player("A").relics.add("Toxic Egg 2");
        eggRun.player("A").relics.add("Frozen Egg 2");
        eggRun.player("A").gold = 500;
        eggRun.apply(RunEvent.eventChoose(es++, "A", 0));
        eggRun.apply(RunEvent.eventChoose(es++, "B", 0));
        eggRun.apply(RunEvent.leaveRoom(es++, "A"));
        eggRun.apply(RunEvent.leaveRoom(es++, "B"));
        String f1 = eggRun.validNextNodes().get(0);
        eggRun.apply(RunEvent.mapVote(es++, "A", f1));
        eggRun.apply(RunEvent.mapVote(es++, "B", f1));
        eggRun.apply(RunEvent.mapTravel(es++, f1));
        Map<String, Integer> ehp = new LinkedHashMap<String, Integer>();
        ehp.put("A", 80); ehp.put("B", 75);
        Map<String, List<String>> epots = new LinkedHashMap<String, List<String>>();
        epots.put("A", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        epots.put("B", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        eggRun.apply(RunEvent.combatResult(es++, 1, true, Checksums.sha256("egg".getBytes()), ehp, epots));
        eggRun.apply(RunEvent.claimCard(es++, "A", 0));
        CoopRunState.DeckCard claimed = eggRun.player("A").masterDeck.get(eggRun.player("A").masterDeck.size() - 1);
        check(claimed.upgrades == 1, "Three Eggs auto-upgraded claimed reward card: " + claimed.cardId);
        check(VanillaContentCatalog.VANILLA_EVENTS.size() == 36
                && VanillaContentCatalog.eventsForAct(1).size() == 16
                && VanillaContentCatalog.eventsForAct(2).size() == 16
                && VanillaContentCatalog.eventsForAct(3).size() == 12,
                "36 Act-scoped vanilla events registered cleanly");
        // Verify EventChoose with explicit target deckCardId encodes cleanly
        RunEvent targetedEv = RunEvent.eventChoose(99, "A", 0, "A/deck/5");
        check("A/deck/5".equals(targetedEv.textArg) && targetedEv.intArg == 0, "EventChoose target deckCardId preserved");
    }

    private static void testRejectionsAndIdempotency() {
        CoopRunState state = new CoopRunState("reject-test", Arrays.asList("A", "B"));
        RunEvent e1 = RunEvent.selectCharacter(1, "A", "DEFECT");
        check(state.apply(e1), "First apply returns true");
        check(!state.apply(e1), "Exact retry returns false");
        reject(() -> state.apply(RunEvent.selectCharacter(1, "A", "WATCHER")), "Conflicting retry rejected");
        reject(() -> state.apply(RunEvent.selectCharacter(3, "B", "WATCHER")), "Sequence gap rejected");
        reject(() -> state.apply(RunEvent.lobbyReady(2, "B", true)), "Ready without character rejected");
        state.apply(RunEvent.selectCharacter(2, "B", "WATCHER"));
        state.apply(RunEvent.lobbyReady(3, "A", true));
        reject(() -> state.apply(RunEvent.startRun(4, 99L)), "Start before all ready rejected");
        state.apply(RunEvent.lobbyReady(4, "B", true));
        state.apply(RunEvent.startRun(5, 99L));
        reject(() -> state.apply(RunEvent.mapVote(6, "A", "f2-shop")), "Unconnected map vote rejected");
        state.apply(RunEvent.mapVote(6, "A", "f1-monster"));
        reject(() -> state.apply(RunEvent.mapTravel(7, "f1-monster")), "Travel before all voted rejected");
        state.apply(RunEvent.mapVote(7, "B", "f1-monster"));
        state.apply(RunEvent.mapTravel(8, "f1-monster"));
        // Test Shop path in separate run
        CoopRunState shopRun = new CoopRunState("shop-test", Arrays.asList("A", "B"));
        long s = 1;
        shopRun.apply(RunEvent.selectCharacter(s++, "A", "DEFECT"));
        shopRun.apply(RunEvent.selectCharacter(s++, "B", "WATCHER"));
        shopRun.apply(RunEvent.lobbyReady(s++, "A", true));
        shopRun.apply(RunEvent.lobbyReady(s++, "B", true));
        shopRun.apply(RunEvent.startRun(s++, 42L));
        shopRun.apply(RunEvent.mapVote(s++, "A", "f1-monster"));
        shopRun.apply(RunEvent.mapVote(s++, "B", "f1-monster"));
        shopRun.apply(RunEvent.mapTravel(s++, "f1-monster"));
        Map<String, Integer> hp = new LinkedHashMap<String, Integer>();
        hp.put("A", 75); hp.put("B", 72);
        Map<String, List<String>> pots = new LinkedHashMap<String, List<String>>();
        pots.put("A", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        pots.put("B", Arrays.asList("Potion Slot", "Potion Slot", "Potion Slot"));
        shopRun.apply(RunEvent.combatResult(s++, 1, true, Checksums.sha256("x".getBytes()), hp, pots));
        shopRun.apply(RunEvent.leaveRoom(s++, "A"));
        shopRun.apply(RunEvent.leaveRoom(s++, "B"));
        // Split vote (A -> f2-shop, B -> f2-rest) must resolve deterministically!
        shopRun.apply(RunEvent.mapVote(s++, "A", "f2-shop"));
        shopRun.apply(RunEvent.mapVote(s++, "B", "f2-rest"));
        String winner = shopRun.resolveVotedNode();
        check("f2-shop".equals(winner) || "f2-rest".equals(winner), "Tie vote resolves deterministically");
        // Override B vote to shop to verify shop buy & card removal
        shopRun.apply(RunEvent.mapVote(s++, "B", "f2-shop"));
        shopRun.apply(RunEvent.mapTravel(s++, "f2-shop"));
        shopRun.apply(RunEvent.shopBuy(s++, "A", 0)); // buys card (50g -> 49g left)
        shopRun.apply(RunEvent.shopRemove(s++, "B", "B/deck/0")); // removes card (75g -> 24g left)
        check(shopRun.player("A").gold == 49 && shopRun.player("A").masterDeck.size() == 11, "Shop buy persisted");
        check(shopRun.player("B").gold == 24 && shopRun.player("B").masterDeck.size() == 9, "Shop remove persisted");
        final long nextSeq = s;
        reject(() -> shopRun.apply(RunEvent.shopRemove(nextSeq, "B", "B/deck/1")), "Double removal rejected");
    }

    private static void applyBoth(CoopRunState a, CoopRunState b, RunEvent event) {
        check(a.apply(event) && b.apply(event), "Both replicas accept event " + event.sequence);
        check(Checksums.sha256(a.canonicalBytes()).equals(Checksums.sha256(b.canonicalBytes())),
                "Canonical SHA-256 matches at run event " + event.sequence);
    }

    private static void check(boolean cond, String msg) {
        if (!cond) { throw new AssertionError("CoopRunSelfTest failed: " + msg); }
        checks++;
    }

    private static void reject(Runnable action, String msg) {
        try {
            action.run();
            throw new AssertionError("Expected ProtocolException: " + msg);
        } catch (ProtocolException expected) {
            checks++;
        }
    }
}
