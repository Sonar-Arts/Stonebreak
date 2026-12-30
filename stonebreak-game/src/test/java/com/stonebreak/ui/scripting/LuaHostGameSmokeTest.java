package com.stonebreak.ui.scripting;

import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.runtime.NativeUi;
import com.openmason.engine.ui.runtime.Wire;
import com.stonebreak.ui.fidelity.UiTools;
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
        assertEquals(List.of(), check("local slots = {'resume', 'quit'} return #slots"));
        List<UiValue> found = check("local x = = 1");
        assertEquals(1, found.size(), found.toString());
        assertEquals("SYNTAX", Wire.text(Wire.get(found.getFirst(), "code")));
        assertEquals(1, Wire.whole(Wire.get(found.getFirst(), "line")));
    }

    private static List<UiValue> check(String lua) {
        return Wire.items(UiTools.ask("script_check", UiValue.of(lua), UiValue.of("main.lua")));
    }
}
