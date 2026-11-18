package io.spirecoop.mod;

import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import javassist.CannotCompileException;
import javassist.expr.ExprEditor;
import javassist.expr.NewExpr;

/** Original damage/death flags execute; the isolated team controller owns the end screen. */
@SpirePatch(clz = AbstractPlayer.class, method = "damage")
public final class IsolatedDeathScreenPatch {
    @SpireInstrumentPatch
    public static ExprEditor instrument() {
        return new ExprEditor() {
            @Override public void edit(NewExpr expression) throws CannotCompileException {
                if ("com.megacrit.cardcrawl.screens.DeathScreen".equals(expression.getClassName())) {
                    expression.replace("{ if (io.spirecoop.mod.IsolatedAchievementPatch.allowMissingDungeon()) { $_ = null; } else { $_ = $proceed($$); } }");
                }
            }
        };
    }
}
