package com.meld

import kotlin.concurrent.Volatile

/**
 * Errors Meld handles and that are still worth knowing of: Spotify answering in a way this client cannot
 * read, a bug in reading an answer. The user sees a message and carries on; without this nobody else hears.
 *
 * The app's crash reporting takes them when the user has it on ([sink] is set then, by the platform); with
 * it off, and in tests, they go nowhere.
 */
object MeldReports {
    /** A report is one distinct problem: the same one is told once a run, and a run tells this many at most. */
    private const val MAX_REPORTS = 20

    /** Where the reports go, with the area of Meld each comes from. */
    @Volatile
    var sink: ((error: Throwable, area: String) -> Unit)? = null

    // Replaced whole, never changed: two threads that report at once can at worst both send the same problem.
    @Volatile
    private var told: Set<String> = emptySet()

    fun handled(
        error: Throwable,
        area: String,
    ) {
        val sink = sink ?: return
        val key = area + ":" + scrubReportText(error.message.orEmpty()) + ":" + error.cause?.let { it::class.simpleName }
        val seen = told
        if (key in seen || seen.size >= MAX_REPORTS) return
        told = seen + key
        // Telling of a problem must never be one.
        runCatching { sink(error, area) }
    }

    /** For tests: a run that starts over. */
    internal fun reset() {
        told = emptySet()
    }
}

private val SPOTIFY_URI = Regex("""spotify:([a-z]+):[A-Za-z0-9]+""")
private val JSON_EXCERPT = Regex("""JSON input:.*""", RegexOption.DOT_MATCHES_ALL)
private const val MAX_REPORT_TEXT = 300

/**
 * [text] of an error with what could name something of the user's taken out: the id of a Spotify address
 * (which kind of thing it is stays), and the piece of the response a JSON parser quotes in its message.
 */
fun scrubReportText(text: String): String =
    text
        .replace(JSON_EXCERPT, "JSON input: <removed>")
        .replace(SPOTIFY_URI, "spotify:$1:<id>")
        .take(MAX_REPORT_TEXT)

/**
 * Whether a crash report is Meld's to look at, from its tags and the frames of its stack (class, method):
 * a problem Meld handled and reported itself, a crash or a hang with Meld's code on the stack, or a
 * playback error on a song still filed under a Spotify id. Everything else is the app under Meld's.
 */
fun isMeldsToReport(
    tag: (String) -> String?,
    frames: Sequence<Pair<String?, String?>>,
): Boolean =
    tag("meld.handled") == "true" ||
        tag("playback.video_id")?.startsWith("spotify:") == true ||
        frames.any { (module, function) -> isMeldFrame(module, function) }

/**
 * A frame of Meld's code. The release build of Android merges small classes: a lambda of Meld's can sit in
 * a class named after another one, and then only its method name still carries where it came from, with
 * dollars for dots.
 */
fun isMeldFrame(
    module: String?,
    function: String?,
): Boolean = module?.startsWith("com.meld.") == true || function?.contains("com\$meld\$") == true
