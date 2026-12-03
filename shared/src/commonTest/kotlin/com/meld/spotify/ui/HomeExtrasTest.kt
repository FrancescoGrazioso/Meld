package com.meld.spotify.ui

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class HomeExtrasTest {
    /** What the hosts put above the rows: chips, a loading or an error row, and the card of the year's Wrapped. */
    private val hostHeader: HomeHeader = {
        item(key = "home_error") {}
        item(key = "home_chips") {}
        item {}
        items(listOf("a", "b"), key = { it }) {}
        stickyHeader(key = "pinned") { _ -> }
        item(key = "wrapped_card") {}
    }

    @Test
    fun theUsualHomeKeepsTheHostsHeaderAsItIs() {
        assertSame(hostHeader, HomeExtras.None.header(hostHeader))
        assertNull(HomeExtras.None.header(null))
    }

    @Test
    fun aSpotifyOnlyHomeKeepsTheWrappedCardOfTheHostsHeader() {
        // The card comes after what is first from the start, so a card that arrives late does not push the list down.
        assertEquals(listOf("spotify_home_top", "wrapped_card"), keysOf(HomeExtras.Waiting.header(hostHeader)))
    }

    @Test
    fun aSpotifyOnlyHomeHasItsTopAlsoUnderAHostWithoutAHeader() {
        assertEquals(listOf("spotify_home_top"), keysOf(HomeExtras.Waiting.header(null)))
    }

    @Test
    fun theWrappedCardGoesUnderSpotifysChips() {
        val home = HomeExtras(spotifyOnly = true, chips = {})
        assertEquals(listOf("spotify_home_top", "spotify_home_chips", "wrapped_card"), keysOf(home.header(hostHeader)))
        // The chips are above the rows once, not again among them.
        assertEquals(emptyList(), Recorded().also { home.items(it, isWide = false) }.keys)
    }

    private fun keysOf(header: HomeHeader?): List<Any?> = Recorded().also { header?.invoke(it, false) }.keys
}

/** A list that only notes the keys of what is put in it. */
private class Recorded : LazyListScope {
    val keys = mutableListOf<Any?>()

    override fun item(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.() -> Unit,
    ) {
        keys += key
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        repeat(count) { keys += key?.invoke(it) }
    }

    override fun stickyHeader(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.(Int) -> Unit,
    ) {
        keys += key
    }
}
