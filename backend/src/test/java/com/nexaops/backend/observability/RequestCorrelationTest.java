package com.nexaops.backend.observability;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestCorrelationTest {

    @Test
    void keepsSafeIdsAndReplacesMissingOrUnsafeOnes() {
        assertEquals("abc-12345", RequestCorrelation.acceptOrCreate("abc-12345"));
        assertNotEquals("short", RequestCorrelation.acceptOrCreate("short"));
        String replaced = RequestCorrelation.acceptOrCreate("evil\r\ninjected: header");
        assertTrue(replaced.matches("[0-9a-f-]{36}"));
        assertTrue(RequestCorrelation.acceptOrCreate(null).matches("[0-9a-f-]{36}"));
        assertTrue(RequestCorrelation.acceptOrCreate("x".repeat(65)).matches("[0-9a-f-]{36}"));
    }
}
