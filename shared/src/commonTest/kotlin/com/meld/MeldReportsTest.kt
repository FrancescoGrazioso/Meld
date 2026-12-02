package com.meld

import com.meld.spotify.SpotifyError
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MeldReportsTest {
    private val told = mutableListOf<Pair<String, String>>()

    private fun listen() {
        MeldReports.reset()
        MeldReports.sink = { error, area -> told += area to error.message.orEmpty() }
    }

    @AfterTest
    fun stop() {
        MeldReports.sink = null
        MeldReports.reset()
    }

    @Test
    fun aChangeOfSpotifyIsToldOnceHoweverOftenItComesBack() {
        listen()
        repeat(3) { SpotifyError.Changed("home: unexpected response shape") }
        SpotifyError.Changed("search: unexpected response shape")
        assertEquals(listOf("spotify" to "home: unexpected response shape", "spotify" to "search: unexpected response shape"), told)
    }

    @Test
    fun theSamePlaceWithAnotherPlaylistIsTheSameProblem() {
        listen()
        SpotifyError.Changed("Empty page for spotify:page:0JQ5DAqbMKFSi39LMRT0Cy")
        SpotifyError.Changed("Empty page for spotify:page:1111111111111111111111")
        assertEquals(1, told.size)
    }

    @Test
    fun nothingIsToldWhileNobodyListensAndARunTellsOnlySoMuch() {
        MeldReports.reset()
        SpotifyError.Changed("nobody hears this")
        listen()
        repeat(50) { SpotifyError.Changed("problem $it") }
        assertEquals(20, told.size)
    }

    @Test
    fun aSinkThatFailsDoesNotBreakTheCaller() {
        MeldReports.reset()
        MeldReports.sink = { _, _ -> error("reporting is down") }
        assertEquals("still here", SpotifyError.Changed("still here").message)
    }

    @Test
    fun whatCouldNameSomethingOfTheUsersIsTakenOut() {
        assertEquals("fetchPlaylist: spotify:playlist:<id> not found", scrubReportText("fetchPlaylist: spotify:playlist:37i9dQZF1DXcBWIGoYBM5M not found"))
        assertEquals(
            "Unexpected JSON token at offset 12\nJSON input: <removed>",
            scrubReportText("Unexpected JSON token at offset 12\nJSON input: {\"name\":\"My private playlist\"}"),
        )
        assertEquals(300, scrubReportText("x".repeat(1000)).length)
    }
}
