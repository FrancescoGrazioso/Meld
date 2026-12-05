# Distribution packaging

Meld is distributed from its [GitHub releases](https://github.com/FrancescoGrazioso/Meld/releases) and nowhere else. Nothing here publishes to a store, a tap, a bucket or a package repository: the recipes below are kept in step with the app so that a maintainer can adopt them, and each section says what is missing before it could be used.

Metrolist, the app Meld is built on, has its own channels (WinGet, Homebrew, Scoop, the AUR, flatpark, IzzyOnDroid). They carry Metrolist. None of them is fed by this repository, and Meld must not be pushed to them under Metrolist's names.

## FFmpeg build dependency

Desktop CI packages use the [FFmpeg Actions cache](build-performance.md#ffmpeg-cache). Cache misses build and verify the dependency before packaging. The warmer has read-only repository permissions and creates no dependency releases or tags. AUR and Flatpak source builds outside CI use Bytedeco FFmpeg automatically; they need no GitHub cache access or pinned release URL.

## What a release carries

`release.yml` attaches the packages listed in [installation](install/README.md#get-the-package) and a `SHA256SUMS` over all of them. See [releasing](releasing.md).

## Windows installer

`reusable-windows-manager.yml` builds `meld-installer-windows-x64-VERSION.exe`. It is upstream's manager, [MetrolistGroup/MetrolistManager](https://github.com/MetrolistGroup/MetrolistManager) at a pinned commit, with Meld's names put in before the build by `scripts/rebrand_windows_manager.py`, and bound to one release: it downloads `Meld-Desktop-Windows.zip` from the tag of its own version in this repository.

What it writes is what the desktop app reads before it offers an update (`DesktopUpdateManager.kt`): the registry key `HKCU\Software\Meld\Desktop`, `manager\install.json` with the app ID `com.meld.desktop`, and `app\Meld.exe` under `%LOCALAPPDATA%\Programs\Meld`. The script fails when one of those names is no longer where it was in the manager's source, which is what a newer pin has to be checked against. `--purge-data` removes Meld's data only.

The workflow runs the manager's tests, validates the packaged ZIP, and installs, repairs and uninstalls it on the runner. A tester build of every platform runs it too; its artifact there installs nothing, because no release of that version exists to download from.

## Generate recipes

`scripts/generate_distribution.py` fills the templates from a published release. The asset names and checksums come from that release, not from a placeholder. Run it with an authenticated GitHub CLI and an existing stable `tag`:

```sh
mkdir -p build
gh release view "$tag" --repo FrancescoGrazioso/Meld \
  --json tagName,isDraft,isPrerelease,url,publishedAt,body,assets > build/release.json
gh release download "$tag" --repo FrancescoGrazioso/Meld \
  --dir build/distribution-assets --pattern SHA256SUMS \
  --pattern 'meld-installer-windows-*.exe' \
  --pattern 'meld-desktop-linux-*.AppImage' \
  --pattern 'meld-desktop-macos-*.dmg'
python3 scripts/generate_distribution.py \
  --assets build/distribution-assets --release build/release.json \
  --output build/distribution
```

The release workflow does not run it: it is a manual step, for when a recipe is going to be used.

## WinGet

`packaging/winget/` defines version, locale and installer manifests under `manifests/f/FrancescoGrazioso/Meld/VERSION/`. WinGet uses the release-bound MetrolistManager executables for x64 and ARM64, not the portable ZIPs. Their silent options and per-user uninstall identity must match that pinned manager. The generator drops the ARM64 entry for older releases that have no ARM64 installer.

Run `winget validate --manifest PATH` on Windows, then test clean install, upgrade and uninstall before submission. Do not request elevation or purge user data.

After each stable release, the `winget` job in `release.yml` runs [winget-releaser](https://github.com/vedantmgoyal9/winget-releaser), which copies the previous version's manifests from `microsoft/winget-pkgs`, points them at the new x64 and ARM64 installers and opens the upstream PR from the `MetrolistGroup/winget-pkgs` fork. It needs the `WINGET_TOKEN` secret, a classic token with `public_repo` and `workflow` scopes, and skips without it. `fork-user: MetrolistGroup` points it at the org fork. Keep these templates in step with the published manifests, because the generator still renders them for review.

## Homebrew

`packaging/homebrew/meld-music.rb.in` is a cask template for the DMG on macOS and the AppImage on Linux. There is no tap for Meld. The cask and the command are `meld-music`, for the reason given under [Linux](install/linux.md#the-name-on-linux). Preserve Gatekeeper and user data.

Before publishing one, run `brew style --cask PATH` and `brew audit --cask --online TOKEN`, test both architectures and follow [unsigned-app installation](install/macos.md#install-and-verify).

## Scoop

There is no bucket and no manifest for Meld.

## Arch Linux

The source recipe and its check live in `aur/`; `packaging/aur/meld-music-bin/` repackages the release AppImages. The generator writes `aur/release.json` with the binary asset URLs and hashes. Nothing publishes to the AUR. See the [Arch package notes](../packaging/aur/README.md).

## Nix

`flake.nix` uses `appimageTools` for Linux x86_64/aarch64 and pins nixpkgs. On aarch64 and x86_64 macOS, `packaging/nix/darwin.nix` unpacks the release DMG into `Applications/Meld.app` and adds a `bin/meld-music` launcher. It copies the bundle unchanged, so its ad-hoc signature stays valid. The FHS sandbox uses the host's ALSA configuration. Do not add `alsa-plugins` to `extraPkgs`, because its `/etc/alsa` hides the host's PipeWire configuration.

The sandbox includes PipeWire's client library and plugins for native audio output. It includes `glib-networking` and adds its GIO modules to `GIO_EXTRA_MODULES` for WebKitGTK TLS, preserving any existing module paths.

Nix and Arch install `meld-music.desktop`, matching the AppImage desktop file, `StartupWMClass=meld-music` and the Linux window's `meld-music` app ID. On Linux the technical name is `meld-music` everywhere a name is shared with other software (package, command, desktop entry, window class): `meld` is GNOME's diff tool. The application is still shown as Meld.

The root flake reads `packaging/release.json`, the fixed-output hashes of one stable release. **The file is not in the repository yet**: no release with Linux and macOS packages exists, and until one does `nix run github:FrancescoGrazioso/Meld` stops with the instruction to generate it rather than install something else. After the first such release, copy the generated `nix/packaging/release.json` to `packaging/release.json` and commit it, and again after each later one.

```sh
nix build path:./build/distribution/nix
nix run path:./build/distribution/nix
```

Verify login, Secret Service, audio and desktop integration on both Linux architectures, and launch, login and Keychain restoration on both macOS architectures.

## Flatpak

Meld is not on Flathub or flatpark. The source manifest, [`flatpak/com.meld.desktop.yaml`](../flatpak/com.meld.desktop.yaml), is for a local build.

It builds the committed `main` branch of the local checkout with Gradle and network access (`make flatpak-bundle`). It pins Temurin 25.0.5.1+2 for x64 and ARM64, with the vendor's SHA-256 checksums. The JDK stays unstripped because jlink rejects modified JDK libraries. It uses GNOME 51.

Permissions cover Wayland, X11, IPC, DRI, the PipeWire socket at `xdg-run/pipewire-0`, PulseAudio fallback, network, Secret Service, the app's MPRIS name, the tray watcher and tray item name (`org.kde.StatusNotifierItem-2-1`, the app runs as PID 2 in the sandbox), the Unity launcher entry (`com.canonical.Unity` and `com.canonical.Unity.LauncherEntry`, for taskbar playback progress), Downloads and Music. Both JVM and GraalVM native-image builds use the Wayland socket automatically through Nucleus Tao when the X11 socket is disabled. The manifest grants neither the whole home directory nor the session bus. Inside the sandbox the Wayland scale probes cannot reach the compositor and fall back to environment variables, and the download folder chooser sees only Downloads and Music. Omarchy detection requires its OS identity or version tool to be visible inside the sandbox; `OMARCHY_PATH` alone does not trigger rejection. Check login, credentials, local files, downloads, native PipeWire audio and PulseAudio fallback, tray, MPRIS, taskbar progress and GPU rendering in the sandbox.

## Verification

```sh
python3 scripts/test_distribution.py
python3 scripts/test_build_appimage.py
bash -n scripts/build_appimage.sh
shellcheck scripts/build_appimage.sh
actionlint .github/workflows/ci.yml .github/workflows/release.yml .github/workflows/tester-build.yml
```

`scripts/build_appimage.sh` accepts a `GRADLE` executable override and rejects a successful build without a nonempty AppImage.
