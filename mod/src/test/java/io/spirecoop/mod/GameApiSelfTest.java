package io.spirecoop.mod;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/** Metadata inspection only: load classes without initialization; never read static field values. */
public final class GameApiSelfTest {
    private static int found;
    private static int missing;

    public static void main(String[] args) throws Exception {
        check("com.megacrit.cardcrawl.dungeons.AbstractDungeon", "id", "floorNum", "actNum",
                "ascensionLevel", "isAscensionMode", "screen", "player", "currMapNode", "monsterRng",
                "eventRng", "merchantRng", "cardRng", "treasureRng", "relicRng", "potionRng",
                "monsterHpRng", "aiRng", "shuffleRng", "cardRandomRng", "miscRng", "mapRng");
        check("com.megacrit.cardcrawl.core.Settings", "seed", "isDailyRun", "isTrial", "isEndless");
        check("com.megacrit.cardcrawl.characters.AbstractPlayer", "chosenClass", "gold", "masterMaxOrbs",
                "energy", "hand", "drawPile", "discardPile", "exhaustPile", "masterDeck", "stance",
                "relics", "potions", "orbs", "name", "currentHealth", "maxHealth", "currentBlock",
                "isDead", "isDying", "powers");
        check("com.megacrit.cardcrawl.ui.panels.EnergyPanel", "totalCount");
        check("com.megacrit.cardcrawl.core.EnergyManager", "energyMaster");
        check("com.megacrit.cardcrawl.cards.CardGroup", "group");
        check("com.megacrit.cardcrawl.cards.AbstractCard", "cardID", "uuid", "name", "type", "cost",
                "costForTurn", "damage", "baseDamage", "block", "baseBlock", "magicNumber", "baseMagicNumber",
                "upgraded", "timesUpgraded", "misc", "freeToPlayOnce", "exhaust", "isEthereal", "retain", "selfRetain");
        check("com.megacrit.cardcrawl.stances.AbstractStance", "ID");
        check("com.megacrit.cardcrawl.relics.AbstractRelic", "relicId", "counter", "grayscale");
        check("com.megacrit.cardcrawl.potions.AbstractPotion", "ID", "potency", "slot");
        check("com.megacrit.cardcrawl.orbs.AbstractOrb", "ID", "passiveAmount", "evokeAmount");
        check("com.megacrit.cardcrawl.powers.AbstractPower", "ID", "amount", "type");
        check("com.megacrit.cardcrawl.map.MapRoomNode", "room");
        check("com.megacrit.cardcrawl.rooms.AbstractRoom", "phase", "monsters", "cannotLose");
        check("com.megacrit.cardcrawl.monsters.MonsterGroup", "monsters");
        check("com.megacrit.cardcrawl.monsters.AbstractMonster", "id", "nextMove", "intent", "isEscaping",
                "name", "currentHealth", "maxHealth", "currentBlock", "isDead", "isDying", "halfDead", "powers");
        check("com.megacrit.cardcrawl.actions.GameActionManager", "turn");
        check("com.megacrit.cardcrawl.random.Random", "counter");
        check("com.evacipated.cardcrawl.modthespire.Loader", "MODINFOS");
        check("com.evacipated.cardcrawl.modthespire.ModInfo", "ID");
        System.out.println("RESULT found=" + found + " missing=" + missing);
        if (missing != 0) System.exit(1);
    }

    private static void check(String name, String... names) throws Exception {
        Class<?> type = Class.forName(name, false, GameApiSelfTest.class.getClassLoader());
        for (String member : names) {
            Field field = null;
            for (Class<?> current = type; current != null && field == null; current = current.getSuperclass()) {
                try { field = current.getDeclaredField(member); }
                catch (NoSuchFieldException ignored) { }
            }
            if (field == null) {
                missing++;
                System.out.println("MISSING " + name + "." + member);
            } else {
                found++;
                if (Boolean.getBoolean("spirecoop.test.verbose")) System.out.println("OK " + name + "." + member + " : " + field.getType().getName()
                        + (Modifier.isStatic(field.getModifiers()) ? " [static]" : ""));
            }
        }
    }
}
