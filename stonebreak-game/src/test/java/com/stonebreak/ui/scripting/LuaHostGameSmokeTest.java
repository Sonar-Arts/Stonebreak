package com.stonebreak.ui.scripting;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.runtime.NativeUi;
import com.openmason.engine.ui.script.UiScriptChecker;
import com.openmason.engine.ui.script.UiScriptDiagnostic;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * #283: the engine's native UI runtime loads and compiles Lua from the game module (its own
 * test JVM, module path and working directory), not just inside the engine.
 */
@Tag("regression")
class LuaHostGameSmokeTest {

    @Test
    void codeBehindRunsThroughTheEngineLuaHost() {
        assumeTrue(MasonPaint.isAvailable(), "the native UI library is not built");
        NativeUi.require();
        assertEquals(List.of(), UiScriptChecker.check("local slots = {'resume', 'quit'} return #slots", "main.lua"));
        List<UiScriptDiagnostic> found = UiScriptChecker.check("local x = = 1", "main.lua");
        assertEquals(1, found.size(), found.toString());
        assertEquals(UiScriptDiagnostic.Code.SYNTAX, found.getFirst().code());
        assertEquals(1, found.getFirst().line());
    }
}
