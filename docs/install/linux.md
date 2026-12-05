# Install on Linux

## Requirements and download

Release AppImages target x64 and ARM64 on glibc-based distributions. The packaging workflow builds on Ubuntu 24.04; that does not establish compatibility with every older distribution. The AppImage carries everything the app runs on, FFmpeg included; no Java installation is needed.

Choose x64 for `uname -m` output `x86_64`, or ARM64 for `aarch64`. Get the matching package from [Meld's releases](README.md#get-the-package).

Use X11 or XWayland. Login needs GTK3/WebKitGTK 4.1. Saved credentials need Secret Service, libsecret, `secret-tool` and `dbus-send`. Native audio output uses PipeWire 1.2.7 or newer and does not require the PipeWire ALSA plugin. When PipeWire is unavailable, Metrolist uses Java Sound; PulseAudio playback through that fallback needs your distribution's ALSA integration. On X11 window managers without a desktop session service, Keep screen on needs `libXss`. See [Linux setup](../desktop.md#linux-login) and [audio setup](../desktop.md#linux-audio-setup). Startup rejects Omarchy when `os-release` identifies it or its `omarchy-version` tool exists in a standard install path or under `OMARCHY_PATH`, and links to [stopomarchy.org](https://stopomarchy.org/). Configuration directories, pacman repository entries and environment paths without the tool do not trigger rejection.

### The name on Linux

The application is Meld, and that is what its window and menu entry say. Wherever a name is shared with other software, it is `meld-music`: the desktop entry `meld-music.desktop`, the window class, and the package and command of the recipes below. `meld` on Linux is GNOME's diff tool, and the two must be able to live on one system.

## Install and verify

1. [Verify the checksum](README.md#verify-a-download).
2. Move the AppImage to a directory you own and keep its filename for the commands below.
3. Mark it executable and run it:

```sh
chmod u+x -- ./meld-desktop-linux-x64-VERSION.AppImage
./meld-desktop-linux-x64-VERSION.AppImage
```

Substitute the downloaded filename. Check playback, sign-in and retained credentials after restart.

The first launch adds Meld to the application menu. If a tool such as Gear Lever already manages the launcher, Meld skips its own registration when launched with a nonempty `DESKTOPINTEGRATION` setting. To skip it when launching by hand, run:

```sh
DESKTOPINTEGRATION=1 ./meld-desktop-linux-x64-VERSION.AppImage
```

This does not remove launchers already present.

## Package managers

Nothing publishes Meld to a package manager yet. The `metrolist` packages of Homebrew, the AUR, Nix and flatpark install Metrolist, not Meld.

The repository keeps recipes a maintainer can adopt, none of them published:

- **Arch Linux:** `meld-music-bin`, which repackages the release AppImages, and `meld-music-git`, which builds from source. See the [Arch package notes](../../packaging/aur/README.md).
- **Flatpak:** a manifest for a local build, `flatpak/com.meld.desktop.yaml`. Inside its sandbox the download folder can only be Downloads or Music. See [distribution](../distribution.md#flatpak).

### Nix

The repository's flake wraps the release AppImage for x86_64 and aarch64 Linux, once a release with Linux packages exists and its hashes are in `packaging/release.json`:

```sh
nix run github:FrancescoGrazioso/Meld
nix profile install github:FrancescoGrazioso/Meld
```

Homebrew only installs from trusted taps, so `brew trust` is needed once.

The cask installs the AppImage and its application menu entry. If `~/.local/share/applications/com.metrolist.desktop.desktop` already exists, run `brew install --cask --force metrolistgroup/tap/metrolist` so Homebrew can replace it. The formula unpacks the AppImage and adds a `metrolist` command, so FUSE is not needed. `brew info metrolistgroup/tap/metrolist` shows how to add the formula's desktop entry to your application menu. Update the formula with `brew upgrade metrolist`, or the cask with `brew upgrade --cask metrolist`.

## Nix

The repository flake wraps the release AppImage for x86_64 and aarch64 Linux. Run it once, or install it into your profile:

```sh
nix run github:MetrolistGroup/Metrolist
nix profile install github:MetrolistGroup/Metrolist
```

To use it from a NixOS or Home Manager configuration, add `github:MetrolistGroup/Metrolist` as an input and include `inputs.metrolist.packages.${pkgs.stdenv.hostPlatform.system}.default` in your packages. The flake follows the latest stable release; run `nix flake update metrolist` or `nix profile upgrade` to update.

## Flatpak

[flatpark](https://flatpark.org/apps/com.metrolist.desktop/) repackages the release AppImage as the Flatpak `com.metrolist.desktop` for x86_64 and aarch64:

```sh
flatpak --user remote-add --if-not-exists flatpark https://dl.flatpark.org/flatpark.flatpakrepo
flatpak --user install flatpark com.metrolist.desktop
flatpak run com.metrolist.desktop
```

Inside the sandbox, the download folder can only be Downloads or Music. Update with `flatpak update`.

## Update and uninstall

Release and nightly AppImages carry update information, so [AppImageUpdate](https://github.com/AppImageCommunity/AppImageUpdate) and AppImageLauncher can update them in place. Stable AppImages follow stable releases; the nightly follows nightly builds. To update by hand, back up, quit, then replace the AppImage with a verified download of the same architecture. The app tells you when a release is out and opens its page; it does not replace itself. Deleting an AppImage leaves profile data and music outside it. Sign out first to remove saved sessions, and preserve backups before clearing data.

## Common problems

For silent playback, check that PipeWire is running and the correct output device is selected. If Metrolist fell back to Java Sound, check [ALSA routing](../desktop.md#linux-audio-setup). For blank login, check WebKitGTK and XWayland. For forgotten sign-in, check the unlocked Secret Service collection and [credential recovery](../desktop.md#credentials-and-settings-files). Use the [application log](../desktop.md#logs-and-profiling) to report remaining failures.

### Storage paths

Meld keeps its files in a `meld` directory under each of the XDG base directories, and uses the default home directories when `XDG_DATA_HOME`, `XDG_CONFIG_HOME`, `XDG_CACHE_HOME`, or `XDG_STATE_HOME` is unset, empty, or relative. If an older setup stored files under a relative path, set that variable to the absolute path of the existing directory to keep using those files. Meld does not move them automatically.

### Sonos and DLNA with firewalld

Meld can discover Sonos speakers over mDNS even if the firewall blocks SSDP replies. Other DLNA devices still need SSDP.

Meld sends SSDP searches to `239.255.255.250:1900`. Speakers reply from UDP port 1900 to a temporary local UDP port. Allowing only incoming destination port 1900 does not allow these replies. Meld serves cast audio on TCP port `57643` for the entire session, including song changes. This applies to Google Cast and FCast too. The app reports an error if it cannot bind this port or if the receiver has not requested the stream after 15 seconds of requested playback. A missing request can indicate a firewall, routing or receiver problem.

Check the Wi-Fi or Ethernet interface's zone with `firewall-cmd --get-active-zones`. For a speaker at `192.168.8.50` in the `public` zone, allow its discovery replies and audio requests:

```sh
sudo firewall-cmd --zone=public --add-rich-rule='rule family="ipv4" source address="192.168.8.50/32" source-port port="1900" protocol="udp" accept'
sudo firewall-cmd --zone=public --add-rich-rule='rule family="ipv4" source address="192.168.8.50/32" port port="57643" protocol="tcp" accept'
```

Replace the example IP and zone with your speaker and network. Repeat for each speaker, including members of a Sonos group that fetch audio. Reopen the cast picker after changing the rules. Once discovery and playback work, repeat the same commands with `--permanent` to keep the rules after a restart. See the [firewalld rich rule reference](https://firewalld.org/documentation/man-pages/firewalld.richlanguage.html) for address and port matching.
