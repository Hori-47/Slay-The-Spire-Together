package io.spirecoop.mod;

import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.megacrit.cardcrawl.actions.utility.UseCardAction;
import javassist.CannotCompileException;
import javassist.expr.ExprEditor;
import javassist.expr.MethodCall;

/** Menu-hosted fixtures have no dungeon instance; exhaust gameplay still runs unmodified. */
@SpirePatch(clz = UseCardAction.class, method = "update")
public final class IsolatedAchievementPatch {
    @SpireInstrumentPatch
    public static ExprEditor instrument() {
        return new ExprEditor() {
            @Override public void edit(MethodCall call) throws CannotCompileException {
                if ("com.megacrit.cardcrawl.dungeons.AbstractDungeon".equals(call.getClassName())
                        && "checkForPactAchievement".equals(call.getMethodName())) {
                    call.replace("{ if ($0 != null || !io.spirecoop.mod.IsolatedAchievementPatch.allowMissingDungeon()) { $proceed($$); } }");
                }
            }
        };
    }
    public static boolean allowMissingDungeon() {
        if (ResumableVanillaCombatAdapter.isActiveScope() || CoopRunArena.isActive()) { return true; }
        String harness = System.getProperty("spirecoop.harness");
        String mqArena = System.getProperty("spirecoop.mqArena");
        String coopRun = System.getProperty("spirecoop.coopRun");
        if (!"vanilla-combat-v1".equals(harness) && !"multi-queue-v1".equals(harness) && mqArena == null && coopRun == null) { return false; }
        try { IsolatedRuntime.require(); }
        catch (Exception error) { throw new IllegalStateException("Invalid isolated achievement context", error); }
        return true;
    }
}
