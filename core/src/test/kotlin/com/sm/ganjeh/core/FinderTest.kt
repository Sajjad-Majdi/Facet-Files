package com.sm.ganjeh.core

import org.junit.Assert.assertEquals
import org.junit.Test

class FinderTest {
    @Test fun halfSpaceMayBeMissing() {
        // the half space matches nothing at all too; letters with more than one form match any letter
        assertEquals("%م_%خواهم%".replace("و", "_").replace("ا", "_").replace("ه", "_"), Finder.like("می\u200cخواهم"))
        assertEquals("%a__b%", Finder.like("a%_b"))
    }
}
