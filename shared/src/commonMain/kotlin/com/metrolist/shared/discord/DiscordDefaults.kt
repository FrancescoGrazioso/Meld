package com.metrolist.shared.discord

import com.metrolist.shared.BuildConfig

expect val platformOs: String

fun resolveDiscordButtonLabel(
    configured: String,
    default: String,
    localized: String,
): String = if (configured.isEmpty() || configured == default) localized else configured

object DiscordDefaults {
    const val YOUTUBE_WATCH_URL = "https://music.youtube.com/watch?v="

    const val BUTTON1_LABEL = "Listen on YouTube Music"
    const val BUTTON1_URL_TEMPLATE = "{song.url}"

    const val BUTTON2_LABEL = "Visit Meld"
    private const val PROJECT_URL = "https://github.com/FrancescoGrazioso/Meld"
    const val BUTTON2_URL = PROJECT_URL

    const val STATE_TEMPLATE = "{artist.name}"
    const val DETAILS_TEMPLATE = "{song.name}"
    const val ALBUM_TEMPLATE = "{album.name}"

    // Meld: its own Discord application.
    internal const val DISCORD_APP_ID = "1577777194028114022"
    internal const val API = "https://discord.com/api/v10"
    internal val userAgent = "DiscordBot ($PROJECT_URL, ${BuildConfig.APP_VERSION})"

    const val DISCORD_OAUTH_AUTHORIZE = "https://discord.com/oauth2/authorize"
    const val DISCORD_OAUTH_TOKEN = "$API/oauth2/token"
    // Meld: its own scheme. With Metrolist's, the system hands the answer to whichever of the two apps it likes.
    const val DISCORD_REDIRECT_URI = "meld-auth://discord/callback"

    const val DISCORD_SCOPES = "openid sdk.social_layer_presence"
}
