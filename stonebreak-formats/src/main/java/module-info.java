/**
 * Stonebreak's asset containers (#88): SBO, SBE and SBT, described as data for the engine, which reads them, and what the game takes
 * out of them. They are game formats, so they live with the game and not in the Open Mason engine.
 */
module stonebreak.formats {
    requires transitive openmason.engine.core;
    requires transitive com.fasterxml.jackson.databind;
    requires com.fasterxml.jackson.core;
    requires org.slf4j;

    exports com.stonebreak.format;
    exports com.stonebreak.format.sbo;
    exports com.stonebreak.format.sbe;
    exports com.stonebreak.format.sbt;
}
