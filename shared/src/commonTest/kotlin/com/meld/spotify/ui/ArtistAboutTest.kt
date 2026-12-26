package com.meld.spotify.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class ArtistAboutTest {
    @Test
    fun listenersAreWrittenInThrees() {
        assertEquals("54\u202F321\u202F098", 54321098L.grouped())
        assertEquals("1\u202F000", 1000L.grouped())
        assertEquals("999", 999L.grouped())
        assertEquals("7", 7L.grouped())
    }
}
