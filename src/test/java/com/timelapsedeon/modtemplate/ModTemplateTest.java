package com.timelapsedeon.modtemplate;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ModTemplateTest {
    @Test
    void modIdUsesNeoForgeCompatibleFormat() {
        assertTrue(ModTemplate.MOD_ID.matches("[a-z][a-z0-9_]{1,63}"));
    }
}
