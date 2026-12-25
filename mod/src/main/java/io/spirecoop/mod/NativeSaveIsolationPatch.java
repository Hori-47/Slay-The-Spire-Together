package io.spirecoop.mod;

import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.saveAndContinue.SaveAndContinue;
import com.megacrit.cardcrawl.saveAndContinue.SaveFile;

/**
 * Guarantees that native co-op runs NEVER read, overwrite, or delete vanilla single-player
 * save files in {@code SaveAndContinue}. Co-op persistence is managed exclusively through
 * isolated Host co-op snapshots.
 */
public final class NativeSaveIsolationPatch {
    private NativeSaveIsolationPatch() { }

    @SpirePatch(clz = SaveAndContinue.class, method = "save", paramtypez = {SaveFile.class})
    public static final class BlockVanillaSave {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(SaveFile save) {
            if (NativeCoopSession.isActive()) {
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = SaveAndContinue.class, method = "deleteSave", paramtypez = {AbstractPlayer.class})
    public static final class BlockVanillaDelete {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(AbstractPlayer p) {
            if (NativeCoopSession.isActive()) {
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch(clz = SaveAndContinue.class, method = "saveExistsAndNotCorrupted", paramtypez = {AbstractPlayer.class})
    public static final class BlockVanillaSaveProbe {
        @SpirePrefixPatch
        public static SpireReturn<Boolean> prefix(AbstractPlayer p) {
            if (NativeCoopSession.isActive()) {
                return SpireReturn.Return(Boolean.FALSE);
            }
            return SpireReturn.Continue();
        }
    }
}
