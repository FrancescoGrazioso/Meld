package com.meld.spotify.library

/**
 * An order the user gave a list that Spotify makes and keeps changing: the rows of the home screen, the lists
 * of the car's Spotify folder. It is a list of names, the first one first, and holds every name the user has
 * ever placed, also those the list does not have just now, so that a row that comes back finds its place.
 *
 * Kept in the settings as text, one name a line. The names of what the user turned off are in the same text,
 * see [turnedOffIn]: they say nothing of the order.
 */
internal fun userOrderOf(text: String): List<String> = text.lineSequence().filter { it.isNotEmpty() && it[0] != OFF }.toList()

/**
 * The names of the rows the user turned off. They are only not shown: a row that is off keeps its place, is
 * still listed where the rows are ordered, and is turned on again there.
 */
internal fun turnedOffIn(text: String): Set<String> = text.lineSequence().filter { it.length > 1 && it[0] == OFF }.mapTo(linkedSetOf()) { it.drop(1) }

/** The text the settings keep for the order and for the names that are [off]. */
internal fun List<String>.asUserOrderText(off: Set<String> = emptySet()): String =
    (this + off.toList().takeLast(MAX_PLACED).map { "$OFF$it" }).joinToString("\n")

/** What the line of a name that is turned off starts with; no name has it, see [asOrderName]. */
private const val OFF = '\t'

/** A name as an order keeps it: on one line. */
internal fun String.asOrderName(): String = replace('\n', ' ').replace('\r', ' ').replace(OFF, ' ')

/**
 * The list as the user ordered it. What the [order] names comes first, as it says; what it has never heard of
 * follows, as the list has it: something new turns up at the end, where it moves nothing the user placed.
 * Items that share a name keep the order they came in and move together. An empty [order] changes nothing.
 */
internal fun <T> List<T>.inUserOrder(
    order: List<String>,
    name: (T) -> String,
): List<T> {
    if (order.isEmpty()) return this
    val rank = HashMap<String, Int>()
    order.forEachIndexed { index, placed -> rank.getOrPut(placed) { index } }
    val (placed, new) = partition { name(it) in rank }
    // sortedBy is stable: items of one name stay as they came.
    return placed.sortedBy { rank.getValue(name(it)) } + new
}

/**
 * The order after the user moved, in the list as [shown], the item at [from] to [to], see [userOrderShowing].
 * A move that is not within the list leaves the order as it was.
 */
internal fun userOrderAfterMove(
    shown: List<String>,
    order: List<String>,
    from: Int,
    to: Int,
): List<String> {
    val names = shown.distinct().toMutableList()
    if (from !in names.indices || to !in names.indices) return order
    names.add(to, names.removeAt(from))
    return userOrderShowing(names, order)
}

/**
 * The order that has the list as [shown], which is how the user left it. Every name shown is placed from now
 * on; the names the [order] had and the list does not show follow them, as they were.
 */
internal fun userOrderShowing(
    shown: List<String>,
    order: List<String>,
): List<String> {
    val names = shown.distinct()
    val listed = names.toHashSet()
    return (names + order.filterNot { it in listed }).take(MAX_PLACED)
}

/** As many names as an order keeps: more than any list here has, and an end to what the settings hold. */
private const val MAX_PLACED = 1000
