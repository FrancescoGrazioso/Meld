package com.meld.spotify.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class SpotifyUserOrderTest {
    private fun List<String>.ordered(vararg order: String) = inUserOrder(order.toList()) { it }

    @Test
    fun withoutAnOrderTheListIsAsItCame() {
        val list = listOf("a", "b", "c")
        assertSame(list, list.inUserOrder(emptyList()) { it })
    }

    @Test
    fun whatTheUserPlacedComesFirstAndWhatIsNewFollowsAsItCame() {
        assertEquals(listOf("c", "a", "b"), listOf("a", "b", "c").ordered("c", "a", "b"))
        // "x" and "y" turned up since: at the end, where they move nothing the user placed.
        assertEquals(listOf("c", "a", "b", "x", "y"), listOf("x", "a", "b", "y", "c").ordered("c", "a", "b"))
        // A name the list does not have just now takes no place, and keeps the one it had for when it is back.
        assertEquals(listOf("c", "b"), listOf("b", "c").ordered("c", "gone", "b"))
        assertEquals(listOf("c", "gone", "b"), listOf("b", "gone", "c").ordered("c", "gone", "b"))
    }

    @Test
    fun whatIsTurnedOffIsKeptNextToTheOrderAndChangesNothingOfIt() {
        val text = listOf("b", "a").asUserOrderText(off = setOf("a", "c"))
        assertEquals(listOf("b", "a"), userOrderOf(text))
        assertEquals(setOf("a", "c"), turnedOffIn(text))
        // Turned on again: what is left is the order alone, as it was kept before anything could be turned off.
        assertEquals("b\na", userOrderOf(text).asUserOrderText(turnedOffIn(text) - "a" - "c"))
        assertEquals(emptySet(), turnedOffIn("b\na"))
        // A row can be off without any order given, and Reset leaves nothing.
        assertEquals(emptyList(), userOrderOf(emptyList<String>().asUserOrderText(setOf("x"))))
        assertEquals("", emptyList<String>().asUserOrderText())
        // No name can pass for one that is off.
        assertEquals(" name", "\tname".asOrderName())
    }

    @Test
    fun itemsOfOneNameMoveTogetherAndKeepTheirOrder() {
        val rows = listOf("more:1", "mixes:1", "more:2")
        assertEquals(listOf("more:1", "more:2", "mixes:1"), rows.inUserOrder(listOf("more", "mixes")) { it.substringBefore(':') })
        // Named twice in the order, a name counts where it is first.
        assertEquals(listOf("a", "b"), listOf("b", "a").ordered("a", "b", "a"))
    }

    @Test
    fun aMovePlacesEverythingShownAndKeepsTheNamesThatAreNotShown() {
        // The first move of all: there was no order, and now every row has a place.
        assertEquals(listOf("c", "a", "b"), userOrderAfterMove(listOf("a", "b", "c"), emptyList(), from = 2, to = 0))
        assertEquals(listOf("b", "c", "a"), userOrderAfterMove(listOf("a", "b", "c"), emptyList(), from = 0, to = 2))
        // "gone" is not on screen: it follows what is, and is still there.
        assertEquals(listOf("b", "a", "gone"), userOrderAfterMove(listOf("a", "b"), listOf("gone", "a", "b"), from = 1, to = 0))
        // A move to nowhere changes nothing.
        assertEquals(listOf("a", "b"), userOrderAfterMove(listOf("a", "b"), listOf("a", "b"), from = 0, to = 5))
        assertEquals(listOf("a", "b"), userOrderAfterMove(listOf("a", "b"), listOf("a", "b"), from = -1, to = 0))
    }

    @Test
    fun whatAMoveLeavesIsWhatTheListIsThenShownAs() {
        val natural = listOf("a", "b", "c", "d")
        var order = emptyList<String>()
        repeat(3) { step ->
            val shown = natural.inUserOrder(order) { it }
            order = userOrderAfterMove(shown, order, from = 3, to = step)
        }
        // "d" to the top, then the new last to second, then the new last to third.
        assertEquals(listOf("d", "c", "b", "a"), natural.inUserOrder(order) { it })
        // Dragged, the list is kept as it was left.
        assertEquals(listOf("b", "a", "c", "d"), natural.inUserOrder(userOrderShowing(listOf("b", "a", "c", "d"), order)) { it })
    }

    @Test
    fun theOrderIsKeptAsTextOneNameALine() {
        val order = listOf("spotify:section:1", "new-releases", "made for you")
        assertEquals(order, userOrderOf(order.asUserOrderText()))
        assertEquals(emptyList(), userOrderOf(""))
        assertEquals("two lines", "two\nlines".asOrderName())
    }
}
