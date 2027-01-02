package com.stonebreak.network.server.recording;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The rules that the C++ server is tested with are the registries' ({@link RuleTables} writes the file again). */
class RuleTablesTest {

    @Test
    void theFileIsWhatTheRegistriesSay() throws Exception {
        assertEquals(RuleTables.tables(), new ObjectMapper().readTree(RuleTables.FILE.toFile()));
    }
}
