package io.spirecoop.mod;

import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.monsters.AbstractMonster;

/**
 * Guards vanilla singleplayer boss victory screen/dungeon side effects strictly while
 * ResumableVanillaCombatAdapter executes inside its co-op GlobalScope. Vanilla singleplayer is untouched.
 */
public final class CoopBossVictoryPatch {
    @SpirePatch(clz = AbstractMonster.class, method = "onBossVictoryLogic")
    public static final class OnBossVictory {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(AbstractMonster __instance) {
            if (ResumableVanillaCombatAdapter.isActiveScope()) {
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = AbstractMonster.class, method = "onFinalBossVictoryLogic")
    public static final class OnFinalBossVictory {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(AbstractMonster __instance) {
            if (ResumableVanillaCombatAdapter.isActiveScope()) {
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }
}
