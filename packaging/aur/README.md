# Arch package

Meld publishes no AUR packages itself. This directory keeps recipes a maintainer can adopt: `packaging/aur/meld-music-bin/` repackages the release AppImages for x86_64 and aarch64, and the repository's `aur/` directory holds the `meld-music-git` source recipe, desktop file and build check.

The packages are called `meld-music` because `meld` is GNOME's diff tool on Arch, as it is in every distribution; the application itself is still Meld. Neither recipe has been built on Arch yet, and no Linux release exists so far: `meld-music-bin` carries `SKIP` where its checksums go until the first one.

The distribution generator copies this file and emits `aur/release.json` with the stable version, public release URLs and verified Linux AppImage SHA-256 hashes. Use those values for `pkgver` and `sha256sums_*` in `meld-music-bin` on each release, and reset `pkgrel` to 1. The source recipe's `pkgver()` follows `appVersion` and Git history, so stable asset updates must not replace it.

Nothing publishes to AUR automatically. Regenerate `.SRCINFO` with `makepkg --printsrcinfo`, then copy `PKGBUILD` and `.SRCINFO` (plus `meld-music.desktop` for `meld-music-git`) into the AUR checkout and push. Generate the `meld-music-git` `.SRCINFO` outside this repository, because inside it the recipe switches to the local tree.
