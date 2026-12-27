<div align="center">
<img src="fastlane/metadata/android/en-US/images/icon.png" width="160" height="160" style="display: block; margin: 0 auto"/>
<h1>Meld</h1>
<p>A music client that fuses Spotify and YouTube Music into one seamless experience</p>

[![Latest release](https://img.shields.io/github/v/release/FrancescoGrazioso/Meld?style=for-the-badge)](https://github.com/FrancescoGrazioso/Meld/releases/latest)
[![GitHub license](https://img.shields.io/github/license/FrancescoGrazioso/Meld?style=for-the-badge)](https://github.com/FrancescoGrazioso/Meld/blob/main/LICENSE)
[![Downloads](https://img.shields.io/github/downloads/FrancescoGrazioso/Meld/total?style=for-the-badge)](https://github.com/FrancescoGrazioso/Meld/releases)

[![Discord](https://img.shields.io/badge/Discord-Join%20the%20server-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/bmjByBU6c8)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-Support%20Meld-ffdd00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://buymeacoffee.com/francescogm)

</div>

## What is Meld?

**Meld** brings your Spotify account and YouTube Music together in one player. Your Spotify library, home feed and search are in the app; the audio comes from YouTube Music.

The name says what it does: it **melds** two music platforms into a single place to listen.

Meld is built on [Metrolist](https://github.com/MetrolistGroup/Metrolist). Everything that is not about Spotify is Metrolist's work, and Meld follows it release by release.

### Why Meld?

- **Your Spotify, as you left it** — playlists, folders, liked songs, saved albums and followed artists, with Spotify's own home feed and search
- **YouTube Music's catalogue** — every Spotify track is matched to a YouTube Music song and played from there, rare tracks, live versions and remixes included
- **No setup** — sign in to Spotify inside the app. No developer dashboard, no Client ID
- **No Spotify Premium needed** — Meld reads your library from Spotify and never streams from it, so a free account is enough
- **More than a phone app** — the same app runs on Android, iOS, Windows, macOS and Linux

## Platforms

| Platform | State |
|---|---|
| Android | Available |
| Windows | Available (installer and portable ZIP, x64) |
| Linux | Available (AppImage, x64 and ARM64) |
| macOS | Available (DMG for Apple Silicon and for Intel, not signed by Apple) |
| iOS | Available (unsigned IPA, to sign and sideload) |

iOS is the youngest of the five. Your Spotify library, home feed, search, playback and likes are there; downloading Spotify lists and the files on your device are not yet.

## Features

### Your Spotify library
- **Playlists and folders, liked songs, saved albums, followed artists** in the Library, next to what you have on YouTube Music, with a filter to see Spotify alone and a switch to keep it out of the Library's own list. The Library's sorts order them too: by date added, by what you played last, by name, by number of songs
- **Edit your playlists** — add, remove and reorder songs, rename a playlist, change its description, create and delete playlists, follow and unfollow those of others. Changes go to your Spotify account
- **Add to a Spotify playlist** from any song of the app, or a whole list at once; the playlists that already have the song are marked
- **Albums and artists** — save an album, follow an artist. An artist's page has what Spotify's has: popular tracks, albums, singles and EPs, the artist's playlists and the ones they are on, the albums they appear on, similar artists and the artist's own words
- **Pin** a playlist, an album or an artist to the Speed dial
- **Switch Spotify off** without signing out — Meld then shows nothing of Spotify's and asks it for nothing, until you switch it back on

### Home and search
- **Spotify's home feed** on the Home screen, with the new releases of the artists you follow and the full list one tap away
- **Only Spotify on Home** — an option that replaces YouTube Music's recommendations with the Spotify feed and its categories, and keeps the rows made of your own listening
- **Rows that follow what you play** — Spotify's own feed follows what is played on Spotify, and stands still for someone who listens in Meld. Meld adds rows made from your listening history, which stays on your device: mixes for you, artists like the ones you play most, their new releases, and albums you have only heard part of
- **Search Spotify** from the search screen, with the complete song menu on every result

### Playback
- **Matching** — each Spotify track is matched to a YouTube Music song by title, artists, album and length, and the match is remembered
- **The queue fills as you listen** — a playlist of a thousand songs starts at once; shuffle draws from the whole list and, switched off, gives the list back in its own order; a queue you closed the app on goes on from where it was
- **Songs Spotify took down still play** — a track that is "not available on Spotify" plays from YouTube Music like any other, and you can choose its version
- **Choose the YouTube version** — when a track is matched to the wrong video, pick another result or paste a YouTube link; the choice is kept, and it is included in backups
- **Radio** from any Spotify track
- **Downloads** — download a list, or keep it downloaded so that new songs are fetched by themselves
- **Android Auto** — a Spotify folder with your liked songs and playlists

### Likes
- **Like on Spotify too** — a song you like in Meld is saved to your Spotify Liked Songs
- **Bring in Spotify likes** — the songs you liked on Spotify are liked in Meld, in the order you liked them
- **Send likes to YouTube Music** — on by default; turn it off to keep those likes in Meld only

### Files on your device
- **Local files** in the Library, on Android and on the desktop (your music folder), as songs or by album and artist
- They are queued, liked and put in playlists like any song. In a Spotify playlist a file is kept by Meld alone: nothing is sent to Spotify, and it plays after the playlist's tracks
- On Android, a cover of your choice for any file
- **Videos**, when you switch them on in the list: a music video saved on the device is a song too, played for its sound

### Everything Metrolist does
Background playback, synced lyrics, Listen Together, a YouTube Music account with library sync, downloads and offline playback, audio normalization, tempo and pitch, sleep timer, widgets, Discord Rich Presence, Last.fm and ListenBrainz scrobbling, casting, themes, your year in music each December, and the rest of what [Metrolist](https://github.com/MetrolistGroup/Metrolist) offers. Meld adds one thing of its own there: SponsorBlock can also skip the non-music parts of songs.

### Not here yet: Qobuz lossless

The previous, Android-only version of Meld had an experimental option to play lossless audio from Qobuz. It is **not in this version**. During 2026 Qobuz changed how clients sign in and get their streams, and the community-run services the old option depended on were never reliable enough to build on. It is being redone properly and will come in a later update.

## Download

<div align="center">
<a href="https://github.com/FrancescoGrazioso/Meld/releases/latest/download/Meld.apk"><img src="https://github.com/machiav3lli/oandbackupx/blob/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" alt="Get it on GitHub" height="82"></a>
</div>

> **Android:** tap the badge above, or download **Meld.apk** from the [Releases page](https://github.com/FrancescoGrazioso/Meld/releases) and open it on your device. You may need to allow installation from unknown sources in your phone's settings.
>
> **Windows:** the same [Releases page](https://github.com/FrancescoGrazioso/Meld/releases) has the installer, which also lets the app update itself, and a portable ZIP.
>
> **macOS:** a DMG for Apple Silicon and one for Intel. The app is not signed by Apple, so macOS asks before opening it the first time; the [macOS guide](docs/install/macos.md) shows how.
>
> **Linux:** an AppImage for x64 and one for ARM64.
>
> **iOS:** `Meld.ipa` is unsigned and is not on the App Store: sign and install it with a sideloading tool, as the [iOS guide](docs/install/ios.md) describes.
>
> Step-by-step guides for every platform, with how to check a download, are in [docs/install](docs/install/README.md).
>
> **Coming from an older Meld?** Install the new version over it: your library, likes, playlists and the YouTube versions you chose are carried over.

## Community

Questions, bug reports, requests and the builds that are tried before a release are on [Meld's Discord server](https://discord.gg/bmjByBU6c8). It is the quickest way to reach the developer and the other people who use the app.

<div align="center">

**Enjoying Meld?** Consider supporting the project

<a href="https://buymeacoffee.com/francescogm"><img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-ffdd00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black" alt="Buy Me a Coffee"></a>

</div>

## Setup

1. In Meld, open **Integrations → Spotify** from the profile menu
2. Sign in: a Spotify sign-in page opens inside the app. E-mail and password, Facebook and, on Android and iOS, Google all work there
3. Your library appears in the Library and Spotify's feed on Home. Both can be switched off in the same settings page
4. Optional, in the same page: **Only Spotify on Home**, the like options, and the rows made from your listening

> **Note:** no developer account, Client ID or external setup is needed. A free Spotify account works.

> **Android:** for reliable playback, disable battery optimization for Meld (**Settings → Apps → Meld → Battery → Unrestricted**). Without this Android may throttle the app and songs can take long to start.

## How the Spotify integration works

1. **Sign-in** — you sign in on Spotify's own page, inside the app. Meld keeps the session of that sign-in on your device and uses it to talk to Spotify as Spotify's web player does. It never sees or stores your password.
2. **Data** — your library, the home feed, search and the playlist edits go through the same requests Spotify's web player makes. Spotify changes these from time to time; Meld follows a list of them that is updated without a new release, and tells you when Spotify has changed something it cannot follow yet.
3. **Playback** — nothing is played from Spotify. A track about to play is looked up on YouTube Music and the best match is played; a match that is not sure enough is still played, and never liked or saved in your name.
4. **Your listening stays with you** — the rows on Home that follow what you play are worked out on your device from the app's own history. Spotify is asked only about the artists involved.
5. **Crash reports are opt-in** — nothing is sent unless you turn on crash reports in the privacy settings.

## Building from source

Meld is a Kotlin Multiplatform project and needs **JDK 25**.

```
./gradlew :androidApp:assembleDebug          # Android, debug
./gradlew :desktopApp:createDistributable    # Windows, macOS or Linux, for the system you build on
./gradlew :shared:desktopTest --tests "com.meld.*"
```

iOS is built on a Mac with Xcode; see [development](docs/development.md#ios).

Optional keys go in `local.properties`, or in the repository's secrets for GitHub Actions: `LASTFM_API_KEY` and `LASTFM_SECRET` for Last.fm, `SENTRY_DSN` for crash reports. The app builds and runs without them.

Meld's own code lives in the `com.meld` packages; the rest is Metrolist's, kept as close to upstream as possible.

## FAQ

### Q: How do I download and install Meld?

Go to the [latest release](https://github.com/FrancescoGrazioso/Meld/releases/latest). On Android download **Meld.apk** and open it; you may need to allow "Install from unknown sources". For Windows take the installer, or the portable ZIP, from the same page; the macOS, Linux and iOS packages are there too. You do **not** need the source code files. The [installation guides](docs/install/README.md) go through each platform.

### Q: I saw a Meld APK on a third-party website, is it safe?

No. GitHub is the only official place for Meld releases. Anything else is not official and can be dangerous.

### Q: Meld is flagged by Malwarebytes or another antivirus, is it infected?

No, it is a false positive. Meld is based on [Metrolist](https://github.com/MetrolistGroup/Metrolist), which is sometimes flagged the same way. Both are open source under the GPL-3.0 license, with all the source code on GitHub.

### Q: Is there a Meld for PC?

Yes: the Windows, macOS and Linux builds are on the [Releases page](https://github.com/FrancescoGrazioso/Meld/releases), next to the ones for Android and iOS.

### Q: I signed in to Spotify but I do not see my playlists

They are in the **Library**; the **Spotify** chip at the top shows them alone. On Home, pull down to refresh (on the desktop, use the refresh button). If a notice says the Spotify session has expired, sign in again from **Integrations → Spotify**.

### Q: I restored a backup and Spotify is not connected

A backup does not carry your Spotify sign-in, on purpose: it is the key to your account, and a backup is a file that gets copied and shared. Sign in again from **Integrations → Spotify**. Your Spotify settings, the YouTube versions you chose and which lists you keep downloaded are in the backup, and show again once you are signed in.

### Q: Can I sign in to Spotify with Google?

On Android and iOS, yes: choose "Continue with Google" on Spotify's sign-in page and Google's own sign-in opens inside the app. On the desktop it has not been confirmed to work yet: if it does not complete there, sign in with your Spotify e-mail and password or with Facebook, setting a password for the account on Spotify's website first if it only has a Google sign-in.

### Q: Songs are not playing, or take long to start

1. **Android: disable battery optimization for Meld** — **Settings → Apps → Meld → Battery → Unrestricted**. This is the most common fix.
2. Check your internet connection.
3. Force stop the app and open it again.
4. The first time a Spotify track plays it has to be found on YouTube Music, which takes a moment. After that the match is remembered.

### Q: I get the wrong song, a cover, or I want another version

1. Open the menu of the track (the three dots, or a right click on the desktop), in a Spotify list or in the player while it plays
2. Choose **"Choose the YouTube version"**
3. Pick one of the results, or paste a YouTube or YouTube Music link
4. The choice is saved and used from then on; the same menu goes back to the automatic match

### Q: A song from Spotify says it is not on YouTube Music

Not everything on Spotify exists on YouTube Music, and some titles are written too differently to be matched with confidence, most often titles in non-Latin scripts. Such tracks are marked in the list. You can choose a version by hand as described above.

### Q: Why does Home not follow what I listen to in Meld?

Spotify's own rows follow what you play on Spotify, and Meld's plays do not reach it. That is why Meld adds rows of its own, made on your device from what you play here. They appear after some listening; the mix of your Spotify likes is there from the start.

### Q: Does Meld work with Bluetooth headphones and in the car?

Yes, with any audio output. For Android Auto:

1. In Android Auto's settings tap the version several times to enable the developer settings
2. In the three-dot menu open "Developer settings"
3. Enable "Unknown sources"

### Q: Do I need Spotify Premium?

No. Meld uses Spotify for your library, home and search, not for audio. Audio comes from YouTube Music. A free Spotify account works.

### Q: Some songs will not play: playback error, age or country restriction

That is a YouTube Music limitation. Some tracks are age-restricted or region-locked and need a signed-in YouTube account:

1. Sign in with your YouTube / Google account from the profile menu
2. Try the song again

If it still does not play, it may be restricted in your country or no longer available.

### Q: What happened to Qobuz lossless?

It is not in this version; see [Not here yet: Qobuz lossless](#not-here-yet-qobuz-lossless). It will come back in a later update, done in a way that does not depend on other people's services.

### Q: Can my Spotify or YouTube account get banned?

**Spotify:** Meld reads your library, home and search from Spotify, and changes your account only when you ask it to: a like, a playlist edit, following an artist or saving an album. It does not stream audio from Spotify or generate plays. Using an unofficial client is outside Spotify's Terms of Service; the risk of action against an account is considered low, but **you use Meld at your own risk**. Use a secondary Spotify account if you are concerned.

**YouTube/Google:** audio is played from YouTube Music through an unofficial client. Google has been stricter with those. To keep the risk low:
- Do not sign in to your Google account in Meld unless you need it, for age-restricted content or to sync your YouTube Music library
- Without a Google sign-in the risk to your Google account is minimal

**Bottom line:** no bans have been reported by Meld users so far. As with any third-party client, nobody can promise the platforms will not change their policies.

### Q: I have a request the dev has not fulfilled

The app is maintained by one developer in his spare time. Please keep questions and requests in their channel on [the Discord server](https://discord.gg/bmjByBU6c8) rather than in DMs or e-mail. Anything that is not about the Spotify side of the app belongs to [Metrolist](https://github.com/MetrolistGroup/Metrolist), and is best asked there.

## Credits

Meld is a fork of [Metrolist](https://github.com/MetrolistGroup/Metrolist), originally created by [Mo Agamy](https://github.com/mostafaalagamy).

### Libraries and Integrations

- [**Better Lyrics**](https://better-lyrics.boidu.dev) — Time-synced lyrics with word-by-word highlighting
- [**metroserver**](https://github.com/MetrolistGroup/metroserver) — Listen Together implementation
- [**MusicRecognizer**](https://github.com/aleksey-saenko/MusicRecognizer) — Music recognition and Shazam API integration

## Disclaimer

This project and its contents are not affiliated with, funded, authorized, endorsed by, or in any way associated with YouTube, Google LLC, Spotify AB, Qobuz, or any of their affiliates and subsidiaries.

Any trademark, service mark, trade name, or other intellectual property rights used in this project are owned by the respective owners.
