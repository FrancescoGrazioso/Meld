# Install on macOS

## Download

Choose the ARM64 DMG for Apple Silicon or the x64 one for Intel from [Meld's releases](README.md#get-the-package). The app needs macOS 15 or later. The package carries everything the app runs on; no Java installation is needed.

Meld is in no Homebrew tap. The `metrolist` cask and formula install Metrolist.

## Install and verify

1. [Verify the checksum](README.md#verify-a-download).
2. Open the DMG and drag Meld to Applications.
3. Eject the image and open Meld.
4. macOS blocks the app because it is not signed with an Apple developer certificate. Use the per-app **Open Anyway** option in System Settings > Privacy & Security, only after verifying the download. Follow [Apple's instructions](https://support.apple.com/en-us/102445).
5. Check playback, login and credential restoration after restart.

Packages are unsigned and unnotarized. Do not disable Gatekeeper globally.

Meld keeps the key that encrypts its sign-ins in your login keychain, under its own entry and apart from Metrolist's. macOS can ask you to allow that access.

## Nix

The repository's flake packages the release DMG for Apple Silicon and Intel Macs, once a release with macOS packages exists and its hashes are in `packaging/release.json`:

```sh
nix run github:FrancescoGrazioso/Meld
nix profile install github:FrancescoGrazioso/Meld
```

The profile gets `Applications/Meld.app` and a `meld-music` command. See [distribution](../distribution.md#nix) for the state of that file.

## Update and uninstall

Back up and quit before replacing the app in Applications. The app tells you when a release is out and opens its page; it does not replace itself. Deleting the app leaves profile data, Keychain credentials and music outside it. Sign out before removing credentials and preserve backups before clearing data.

## Common problems

For architecture or launch failure, confirm the DMG matches the processor and collect the [desktop log](../desktop.md#logs-and-profiling). For credential problems, check [Keychain recovery](../desktop.md#credentials-and-settings-files) before deleting files.
