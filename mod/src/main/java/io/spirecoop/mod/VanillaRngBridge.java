package io.spirecoop.mod;

import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.CardLibrary;
import com.megacrit.cardcrawl.helpers.PotionHelper;
import com.megacrit.cardcrawl.helpers.RelicLibrary;
import com.megacrit.cardcrawl.potions.AbstractPotion;
import com.megacrit.cardcrawl.potions.PotionSlot;
import com.megacrit.cardcrawl.random.Random;
import com.megacrit.cardcrawl.relics.AbstractRelic;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.shop.ShopScreen;
import io.spirecoop.core.PlayerRngSet;
import io.spirecoop.core.PlayerSyncSnapshot;
import io.spirecoop.core.RngCounter;
import io.spirecoop.core.RunRngSet;

import java.util.ArrayList;
import java.util.List;

/**
 * Bidirectional bridge between STS2-aligned core sync types ({@link RunRngSet},
 * {@link PlayerRngSet}, {@link PlayerSyncSnapshot}) and live STS1 vanilla objects
 * ({@link AbstractDungeon} RNG streams and {@link AbstractPlayer}).
 */
final class VanillaRngBridge {
    private VanillaRngBridge() { }

    static Random toStsRandom(RngCounter counter) {
        return new Random(Long.valueOf(counter.seed()), counter.counter());
    }

    static RngCounter fromStsRandom(RngCounter base, Random live) {
        return live == null ? base : base.withCounter(live.counter);
    }

    /** Applies shared RunRngSet streams to AbstractDungeon (used for map generation & combat). */
    static void applyRunRngToDungeon(RunRngSet runRng) {
        AbstractDungeon.mapRng = toStsRandom(runRng.map());
        AbstractDungeon.monsterRng = toStsRandom(runRng.monster());
        AbstractDungeon.monsterHpRng = toStsRandom(runRng.monsterHp());
        AbstractDungeon.aiRng = toStsRandom(runRng.ai());
        AbstractDungeon.shuffleRng = toStsRandom(runRng.shuffle());
        AbstractDungeon.cardRandomRng = toStsRandom(runRng.cardRandom());
        AbstractDungeon.miscRng = toStsRandom(runRng.combatMisc());
        AbstractDungeon.potionRng = toStsRandom(runRng.combatPotion());
    }

    /** Captures shared RunRngSet counters back from AbstractDungeon after map/encounter/combat operations. */
    static RunRngSet captureRunRngFromDungeon(RunRngSet base) {
        return new RunRngSet(
                base.runSeed(),
                fromStsRandom(base.map(), AbstractDungeon.mapRng),
                fromStsRandom(base.monster(), AbstractDungeon.monsterRng),
                fromStsRandom(base.monsterHp(), AbstractDungeon.monsterHpRng),
                fromStsRandom(base.ai(), AbstractDungeon.aiRng),
                fromStsRandom(base.shuffle(), AbstractDungeon.shuffleRng),
                fromStsRandom(base.cardRandom(), AbstractDungeon.cardRandomRng),
                fromStsRandom(base.combatMisc(), AbstractDungeon.miscRng),
                fromStsRandom(base.combatPotion(), AbstractDungeon.potionRng)
        );
    }

    /** Applies local player's out-of-combat PlayerRngSet streams to AbstractDungeon for native STS1 screens. */
    static void applyPlayerRngToDungeon(PlayerRngSet playerRng) {
        AbstractDungeon.cardRng = toStsRandom(playerRng.rewardsCard());
        AbstractDungeon.potionRng = toStsRandom(playerRng.rewardsPotion());
        AbstractDungeon.merchantRng = toStsRandom(playerRng.shops());
        AbstractDungeon.relicRng = toStsRandom(playerRng.relics());
        AbstractDungeon.treasureRng = toStsRandom(playerRng.treasure());
        AbstractDungeon.eventRng = toStsRandom(playerRng.events());
        AbstractDungeon.miscRng = toStsRandom(playerRng.transformations());
        AbstractDungeon.cardBlizzRandomizer = playerRng.cardBlizzRandomizer();
        AbstractRoom.blizzardPotionMod = playerRng.potionBlizzMod();
    }

    /** Captures local player's out-of-combat PlayerRngSet counters back from AbstractDungeon. */
    static PlayerRngSet capturePlayerRngFromDungeon(PlayerRngSet base) {
        return base.withCounters(
                AbstractDungeon.cardRng == null ? base.rewardsCard().counter() : AbstractDungeon.cardRng.counter,
                AbstractDungeon.potionRng == null ? base.rewardsPotion().counter() : AbstractDungeon.potionRng.counter,
                AbstractDungeon.merchantRng == null ? base.shops().counter() : AbstractDungeon.merchantRng.counter,
                AbstractDungeon.relicRng == null ? base.relics().counter() : AbstractDungeon.relicRng.counter,
                AbstractDungeon.treasureRng == null ? base.treasure().counter() : AbstractDungeon.treasureRng.counter,
                AbstractDungeon.eventRng == null ? base.events().counter() : AbstractDungeon.eventRng.counter,
                AbstractDungeon.miscRng == null ? base.transformations().counter() : AbstractDungeon.miscRng.counter,
                AbstractDungeon.cardBlizzRandomizer,
                AbstractRoom.blizzardPotionMod
        );
    }

    /** Captures a full PlayerSyncSnapshot directly from a live STS1 AbstractPlayer. */
    static PlayerSyncSnapshot captureLocalPlayer(String playerId, AbstractPlayer player, PlayerRngSet playerRng) {
        List<PlayerSyncSnapshot.CardEntry> deck = new ArrayList<PlayerSyncSnapshot.CardEntry>(player.masterDeck.size());
        for (AbstractCard c : player.masterDeck.group) {
            deck.add(new PlayerSyncSnapshot.CardEntry(
                    c.cardID, Math.max(0, c.timesUpgraded), c.misc,
                    c.inBottleFlame, c.inBottleLightning, c.inBottleTornado));
        }
        List<PlayerSyncSnapshot.RelicEntry> relics = new ArrayList<PlayerSyncSnapshot.RelicEntry>(player.relics.size());
        for (AbstractRelic r : player.relics) {
            relics.add(new PlayerSyncSnapshot.RelicEntry(r.relicId, r.counter));
        }
        int slots = Math.max(player.potionSlots, player.potions.size());
        List<String> potions = new ArrayList<String>(slots);
        for (int i = 0; i < slots; i++) {
            if (i < player.potions.size() && player.potions.get(i) != null && player.potions.get(i).ID != null) {
                potions.add(player.potions.get(i).ID);
            } else {
                potions.add("Potion Slot");
            }
        }
        int energyMaster = player.energy == null ? 3 : player.energy.energyMaster;
        int purge = Math.max(0, ShopScreen.actualPurgeCost > 0 ? ShopScreen.actualPurgeCost : 75);
        int maxHp = Math.max(1, player.maxHealth);
        int curHp = Math.max(0, Math.min(maxHp, player.currentHealth));
        return new PlayerSyncSnapshot(
                playerId,
                player.chosenClass.name(),
                curHp,
                maxHp,
                Math.max(0, player.gold),
                Math.max(0, Math.min(10, player.masterMaxOrbs)),
                Math.max(0, Math.min(20, energyMaster)),
                Math.max(1, Math.min(20, player.masterHandSize)),
                slots,
                purge,
                Settings.hasRubyKey,
                Settings.hasSapphireKey,
                Settings.hasEmeraldKey,
                deck,
                relics,
                potions,
                playerRng
        );
    }

    /** Writes a post-combat PlayerSyncSnapshot back onto the live native STS1 AbstractPlayer. */
    static void applySnapshotToLocalPlayer(PlayerSyncSnapshot snap, AbstractPlayer player) {
        player.maxHealth = snap.maxHp();
        player.currentHealth = Math.max(0, Math.min(snap.maxHp(), snap.currentHp()));
        player.gold = snap.gold();
        player.masterMaxOrbs = snap.maxOrbs();
        player.masterHandSize = snap.handSize();
        if (player.energy != null) {
            player.energy.energyMaster = snap.energyPerTurn();
        }
        player.masterDeck.clear();
        for (PlayerSyncSnapshot.CardEntry ce : snap.masterDeck()) {
            AbstractCard card = CardLibrary.getCopy(ce.cardId, ce.upgrades, ce.misc);
            card.inBottleFlame = ce.inBottleFlame;
            card.inBottleLightning = ce.inBottleLightning;
            card.inBottleTornado = ce.inBottleTornado;
            player.masterDeck.addToTop(card);
        }
        // Update relic counters (and add any newly acquired relics in order)
        for (int i = 0; i < snap.relics().size(); i++) {
            PlayerSyncSnapshot.RelicEntry re = snap.relics().get(i);
            if (i < player.relics.size() && re.relicId.equals(player.relics.get(i).relicId)) {
                player.relics.get(i).counter = re.counter;
            } else {
                AbstractRelic copy = RelicLibrary.getRelic(re.relicId);
                if (copy != null) {
                    AbstractRelic inst = copy.makeCopy();
                    inst.counter = re.counter;
                    if (i < player.relics.size()) {
                        player.relics.set(i, inst);
                    } else {
                        player.relics.add(inst);
                    }
                }
            }
        }
        player.potionSlots = snap.potionSlots();
        player.potions.clear();
        for (int i = 0; i < snap.potionSlots(); i++) {
            String pid = snap.potions().get(i);
            if ("Potion Slot".equals(pid)) {
                player.potions.add(new PotionSlot(i));
            } else {
                AbstractPotion pot = PotionHelper.getPotion(pid);
                if (pot == null) {
                    player.potions.add(new PotionSlot(i));
                } else {
                    pot.setAsObtained(i);
                    player.potions.add(pot);
                }
            }
        }
        Settings.hasRubyKey = snap.hasRubyKey();
        Settings.hasSapphireKey = snap.hasSapphireKey();
        Settings.hasEmeraldKey = snap.hasEmeraldKey();
    }
}
