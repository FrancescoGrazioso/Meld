package com.metrolist.shared.settings

import com.metrolist.shared.constants.DelegatedSessionDataSyncIdKey
import com.metrolist.shared.constants.DelegatedSessionIdKey
import com.meld.migration.LEGACY_MELD_SPOTIFY_COOKIE_KEY
import com.metrolist.shared.constants.DiscordPendingAuthSessionKey
import com.metrolist.shared.constants.LyricsOpenRouterOAuthKey
import com.metrolist.shared.constants.LyricsOpenRouterOAuthSessionKey
import com.metrolist.shared.constants.RemoteApiClientsKey
import com.metrolist.shared.constants.SendspinCredentialsKey
import com.metrolist.shared.constants.SonosphereTokenKey
import com.metrolist.shared.constants.TealAppPasswordKey

internal val secureSettingsKeys =
    setOf(
        DiscordPendingAuthSessionKey,
        "innerTubeCookie",
        "visitorData",
        "dataSyncId",
        DelegatedSessionIdKey,
        DelegatedSessionDataSyncIdKey,
        "innerTubeAuthUser",
        "lastFmSession",
        "listenBrainzToken",
        SonosphereTokenKey,
        TealAppPasswordKey,
        "lyricsAiApiKey",
        "lyricsAiApiKeys",
        LyricsOpenRouterOAuthKey,
        LyricsOpenRouterOAuthSessionKey,
        "lyricsDeepLApiKey",
        "accountName",
        "accountEmail",
        "accountChannelHandle",
        "accountThumbnail",
        "discordAccessToken",
        "discordRefreshToken",
        "listenTogetherDesktopSession",
        "listenTogetherServerUrl",
        "listenTogetherCustomServers",
        "listenTogetherServerMetadata",
        "deviceConnectPairedDevices",
        RemoteApiClientsKey,
        "listenTogetherPairedRoomCode",
        "spotifySession",
        SendspinCredentialsKey,
        LEGACY_MELD_SPOTIFY_COOKIE_KEY,
    )
