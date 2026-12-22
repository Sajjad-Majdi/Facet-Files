package com.sm.ganjeh.gallery

import com.sm.ganjeh.core.Pic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class LibraryTest {
    private fun album(key: String) = Album(key, key, listOf(Pic(1, key, "a.png", 0, 0, 1, 1, 1, -1, false)))

    @Test fun screenshotFoldersAreFoundThoughTheyHaveNoCard() {
        val camera = album("/s/DCIM/Camera")
        val screens = album("/s/Pictures/Screenshots")
        val none = album(Albums.FAV)
        val lib = Library(emptyList(), listOf(camera), emptyList(), emptyList(), listOf(screens), none, album(Albums.VIDEOS), album(Albums.SHOTS), emptyList())
        assertSame(screens, lib.album("/s/Pictures/Screenshots"))
        assertEquals(listOf(camera, screens), lib.places)
    }

    @Test fun innerKeysNeverShowAsATitle() {
        for (key in listOf(Albums.FAV, Albums.VIDEOS, Albums.SHOTS)) assertFalse('*' in Albums.name(key))
    }

    @Test fun aNameFromALinkHasNothingStorageRefuses() {
        assertEquals("a_b_c_.jpg", Render.safe("a:b?c*.jpg"))
        assertEquals("x_y", Render.safe(" x/y "))
        assertEquals("photo.jpg", Render.safe("  "))
        assertEquals("عکس ۱.png", Render.safe("عکس ۱.png"))
    }
}
