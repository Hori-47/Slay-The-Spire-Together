package io.spirecoop.mod;

import io.spirecoop.core.Command;
import io.spirecoop.core.CardPlayInput;

/** Inputs only. All card effects and expected results are exercised in the real game. */
final class CombatScenario {
    final String name = System.getProperty("spirecoop.fixture", "basic");
    private final String[] owners;
    private final String[] cards;
    CombatScenario() {
        if (starter()) {
            owners = new String[]{"A","A","B","A","B","A","B","A","B"};
            if ("starter-victory".equals(name)) { owners[3]="B"; }
            cards = new String[]{"","","","","","","","",""};
        } else if ("basic".equals(name)) {
            owners = new String[]{"A","B","A","B","B","A","B","A","B"};
            cards = new String[]{"A/bash","B/strike","A/defend","B/defend","B/survivor","","","",""};
        } else if ("generated".equals(name)) {
            owners = new String[]{"A","B","A","B","B","B","B","A","B"};
            cards = new String[]{"A/inflame","B/footwork","A/strike","B/blade-dance",
                    "B/generated/4/1","B/generated/4/2","B/generated/4/3","A/defend","B/defend"};
        } else if ("overflow".equals(name)) {
            owners = new String[]{"A","B","A","B","B","B","A","A","B"};
            cards = new String[]{"A/inflame","B/footwork","A/strike","B/blade-dance",
                    "B/generated/4/1","B/generated/4/2","A/defend","",""};
        } else if ("party3".equals(name)) {
            owners = new String[]{"A","B","C","A","B","C","A","B","C"};
            cards = new String[]{"A/defend","B/defend","C/defend","","","","A/strike","B/strike","C/strike"};
        } else if ("party4choice".equals(name)) {
            owners = new String[]{"A","B","C","D","D","A","B","C","D"};
            cards = new String[]{"A/defend","B/defend","C/defend","D/defend","D/survivor","","","",""};
        } else if ("party4".equals(name)) {
            owners = new String[]{"A","B","C","D","A","B","C","D","D"};
            cards = new String[]{"A/defend","B/defend","C/defend","D/defend","","","","","D/strike"};
        } else if (death()) {
            owners = new String[]{"A","B","A","B","A","B","A","B","A"};
            cards = new String[]{"","","", "fallen".equals(name) ? "B/strike" : "", "","","","",""};
        } else if (targets()) {
            owners = new String[]{"A","B","B","A","A","B","A","B","A"};
            cards = new String[]{"A/bash","B/strike-right","B/strike-left","A/strike","A/strike","B/defend","","",""};
        } else if (poison()) {
            owners = new String[]{"A","B","A","A","B","A","B","A","B"};
            cards = new String[]{"A/bash","B/poison","A/defend","","","","","",""};
        } else { throw new IllegalArgumentException("Unknown combat scenario"); }
    }
    boolean basic() { return "basic".equals(name); }
    boolean starter() { return "starter".equals(name) || "starter-victory".equals(name); }
    int players() { return name.startsWith("party4") ? 4 : "party3".equals(name) ? 3 : 2; }
    boolean death() { return "fallen".equals(name) || "defeat".equals(name) || "retarget".equals(name); }
    boolean targets() { return "targets".equals(name); }
    boolean generated() { return "generated".equals(name) || overflow(); }
    boolean poison() { return "poison".equals(name) || "poison-kill".equals(name); }
    boolean overflow() { return "overflow".equals(name); }
    boolean choice() { return basic() || "party4choice".equals(name); }
    String choiceOwner() { return "party4choice".equals(name) ? "D" : "B"; }
    String choiceCard() { return "party4choice".equals(name) ? "D/strike" : "B/spare-1"; }
    int recordingFrames() { return owners.length * 2 + (choice() ? 1 : 0); }
    String owner(int index) { return owners[index]; }
    Command command(int index, String session, VanillaCombatAdapter adapter) {
        long sequence = 0;
        for (int i=0; i<=index; i++) { if (owners[i].equals(owners[index])) { sequence++; } }
        if (starter() && index==0) { return new Command(session,"A",sequence,"START_BATTLE",new byte[0]); }
        if ("starter-victory".equals(name) && index==3) {
            String card=adapter.automaticCard("B");
            if(card==null){throw new IllegalStateException("Starter hand has no automatic card");}
            return new Command(session,"B",sequence,"PLAY_CARD",adapter.playPayload("B",card));
        }
        String card=cards[index], target="";
        if (targets() && index<5) { target=(index==1 || index==4) ? "enemy/1" : "enemy/0"; }
        else if (card.endsWith("/bash") || card.endsWith("/strike") || card.endsWith("/poison") || card.contains("/generated/")) { target="enemy/0"; }
        return new Command(session, owners[index], sequence, card.isEmpty() ? "END_TURN" : "PLAY_CARD",
                card.isEmpty() ? new byte[0] : new CardPlayInput(card,target).encode());
    }
}
