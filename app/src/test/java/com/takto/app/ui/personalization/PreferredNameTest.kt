package com.takto.app.ui.personalization

import org.junit.Assert.assertEquals
import org.junit.Test

class PreferredNameTest {
    @Test fun trimsUnicodeWhitespaceAndKeepsInteriorSpacing() {
        assertEquals("李  明", normalizePreferredName("\u2003李  明\u00a0"))
        assertEquals("", normalizePreferredName("\t\u2003\n"))
    }

    @Test fun capsLongNamesWithoutSplittingSupplementaryCharacters() {
        val prefix = "a".repeat(47)
        assertEquals(prefix + "𠮷", normalizePreferredName(prefix + "𠮷明"))
    }
}
