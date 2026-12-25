package io.spirecoop.mod;

import com.evacipated.cardcrawl.modthespire.lib.*;
import com.megacrit.cardcrawl.screens.mainMenu.MainMenuScreen;

/** Prevent background menu input while an explicitly guarded test arena owns the screen. */
@SpirePatch(clz=MainMenuScreen.class, method="update")
public final class SandboxMenuPatch {
    @SpirePrefixPatch
    public static SpireReturn<Void> before() {
        return (SandboxArena.isActive() || MultiQueueArena.isActive() || CoopRunArena.isActive()) ? SpireReturn.<Void>Return(null) : SpireReturn.<Void>Continue();
    }
}
