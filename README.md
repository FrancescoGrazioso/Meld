# Lucid

Lucid brings Spotify playlists, YouTube Music playback and local audio into one library. It builds on [Meld](https://github.com/FrancescoGrazioso/Meld) and [Metrolist](https://github.com/MetrolistGroup/Metrolist).

[Releases](https://github.com/sumitsah03690-bit/Lucid/releases) · [Installation](docs/install/README.md) · [Contributing](docs/README.md) · [GPL v3](LICENSE)

## Get Lucid

Open [Lucid Releases](https://github.com/sumitsah03690-bit/Lucid/releases) and look under **Assets** for your platform. If the page is empty, you can build Lucid from source using the commands below. GitHub’s source archives contain code and cannot be installed as apps.

## Listen across services

1. Open **Integrations → Spotify** from the profile menu and sign in to load your playlists.
2. Pick a track. Lucid uses Spotify for library information and searches YouTube Music for the audio. If a cover or live recording plays instead, choose another match.
3. Adjust the Spotify rows on Home in **Integrations → Spotify**. You can keep both services visible or show Spotify alone.

## Features

### Your Spotify library
- **Playlists and folders, liked songs, saved albums, followed artists** in the Library, next to what you have on YouTube Music, with a filter to see Spotify alone
- **Edit your playlists** — add, remove and reorder songs, rename a playlist, change its description, create and delete playlists, follow and unfollow those of others. Changes go to your Spotify account
- **Add to a Spotify playlist** from any song of the app, or a whole list at once; the playlists that already have the song are marked
- **Albums and artists** — save an album, follow an artist, see an artist's albums and the artists their listeners also like
- **Pin** a playlist, an album or an artist to the Speed dial

### Home and search
- **Spotify's home feed** on the Home screen, with the new releases of the artists you follow and the full list one tap away
- **Only Spotify on Home** — an option that replaces YouTube Music's recommendations with the Spotify feed and its categories, and keeps the rows made of your own listening
- **Rows that follow what you play** — Spotify's own feed follows what is played on Spotify, and stands still for someone who listens in Lucid. Lucid adds rows made from your listening history, which stays on your device: mixes for you, artists like the ones you play most, their new releases, and albums you have only heard part of
- **Search Spotify** from the search screen, with the complete song menu on every result

### Playback
- **Matching** — each Spotify track is matched to a YouTube Music song by title, artists, album and length, and the match is remembered
- **The queue fills as you listen** — a playlist of a thousand songs starts at once; shuffle draws from the whole list, and a queue you closed the app on goes on from where it was
- **Choose the YouTube version** — when a track is matched to the wrong video, pick another result or paste a YouTube link; the choice is kept, and it is included in backups
- **Radio** from any Spotify track
- **Downloads** — download a list, or keep it downloaded so that new songs are fetched by themselves
- **Android Auto** — a Spotify folder with your liked songs and playlists

### Likes
- **Like on Spotify too** — a song you like in Lucid is saved to your Spotify Liked Songs
- **Bring in Spotify likes** — the songs you liked on Spotify are liked in Lucid, in the order you liked them
- **Send likes to YouTube Music** — on by default; turn it off to keep those likes in Lucid only

### Files on your device
- **Local files** in the Library, on Android and on the desktop (your music folder), as songs or by album and artist
- They are queued, liked and put in playlists like any song. In a Spotify playlist a file is kept by Lucid alone: nothing is sent to Spotify, and it plays after the playlist's tracks
- On Android, a cover of your choice for any file

### Playback tools

Follow synced lyrics, download tracks for offline listening, set a sleep timer or start a Listen Together room. Platform support varies.

## Building from source

Use JDK 25 and follow the [development guide](docs/development.md) for platform prerequisites. The source still uses the inherited `com.meld` namespace.

```sh
git clone https://github.com/sumitsah03690-bit/Lucid.git
cd Lucid
./gradlew :androidApp:assembleDebug
./gradlew :desktopApp:createDistributable
./gradlew :shared:desktopTest --tests "com.meld.*"
```

## FAQ

### Q: I signed in to Spotify but I do not see my playlists

They are in the **Library**; the **Spotify** chip at the top shows them alone. On Home, pull down to refresh (on the desktop, use the refresh button). If a notice says the Spotify session has expired, sign in again from **Integrations → Spotify**.

### Q: I restored a backup and Spotify is not connected

A backup does not carry your Spotify sign-in, on purpose: it is the key to your account, and a backup is a file that gets copied and shared. Sign in again from **Integrations → Spotify**. Your Spotify settings, the YouTube versions you chose and which lists you keep downloaded are in the backup, and show again once you are signed in.

### Q: Can I sign in to Spotify with Google?

On Android and iOS, yes: choose "Continue with Google" on Spotify's sign-in page and Google's own sign-in opens inside the app. On the desktop it has not been confirmed to work yet: if it does not complete there, sign in with your Spotify e-mail and password or with Facebook, setting a password for the account on Spotify's website first if it only has a Google sign-in.

### Q: Songs are not playing, or take long to start

1. **Android: disable battery optimization for Lucid** — **Settings → Apps → Lucid → Battery → Unrestricted**. This is the most common fix.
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

### Q: Why does Home not follow what I listen to in Lucid?

Spotify's own rows follow what you play on Spotify, and Lucid's plays do not reach it. That is why Lucid adds rows of its own, made on your device from what you play here. They appear after some listening; the mix of your Spotify likes is there from the start.

## Credits

Lucid is a fork of [Meld](https://github.com/FrancescoGrazioso/Meld) by Francesco Grazioso. Meld is a fork of [Metrolist](https://github.com/MetrolistGroup/Metrolist), originally created by [Mo Agamy](https://github.com/mostafaalagamy).

### Upstream Projects

- **InnerTune** — [Zion Huang](https://github.com/z-huang) · [Malopieds](https://github.com/Malopieds)
- **OuterTune** — [Davide Garberi](https://github.com/DD3Boh) · [Michael Zh](https://github.com/mikooomich)

### Libraries and Integrations

- [**Kizzy**](https://github.com/dead8309/Kizzy) — Discord Rich Presence implementation
- [**Better Lyrics**](https://better-lyrics.boidu.dev) — Time-synced lyrics with word-by-word highlighting
- [**SimpMusic Lyrics**](https://github.com/maxrave-dev/SimpMusic) — Lyrics data through the SimpMusic Lyrics API
- [**metroserver**](https://github.com/MetrolistGroup/metroserver) — Listen Together implementation
- [**MusicRecognizer**](https://github.com/aleksey-saenko/MusicRecognizer) — Music recognition and Shazam API integration

## Disclaimer

This project and its contents are not affiliated with, funded, authorized, endorsed by, or in any way associated with YouTube, Google LLC, Spotify AB, Qobuz, or any of their affiliates and subsidiaries.

Any trademark, service mark, trade name, or other intellectual property rights used in this project are owned by the respective owners.
