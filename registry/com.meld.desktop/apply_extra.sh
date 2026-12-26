#!/bin/sh
set -eu

# Runs offline at install time inside org.gnome.Platform. Upstream's Linux
# build is an AppImage: AppRun, the launcher script bin/Meld and the program
# it starts, bin/Meld.bin, a jpackage launcher with its own Java runtime
# beside it. A type-2 AppImage is an ELF stub with a SquashFS appended; it is
# unpacked directly, never executed or mounted, and the AppDir is kept whole
# at /app/extra/meld. The desktop entry, icon and metainfo are installed by
# the manifest at build time.
extra_root="${EXTRA_ROOT:-/app/extra}"
cd "$extra_root"

for f in meld.AppImage appimage-tools.tar.xz; do
    [ -f "$f" ] || { echo "missing extra-data: $f" >&2; exit 1; }
done
rm -rf meld squashfs-root appimage-tools

# --no-same-owner: a system-wide install runs this as root with every
# capability dropped, so restoring recorded ownership would abort the unpack.
bsdtar --no-same-owner -xf appimage-tools.tar.xz
tools=appimage-tools/bin
[ -x "$tools/appimage-offset" ] && [ -x "$tools/unsquashfs" ] \
    || { echo "appimage-tools stack incomplete" >&2; exit 1; }

offset="$("$tools/appimage-offset" meld.AppImage)"
case "$offset" in
    ''|*[!0-9]*) echo "appimage-offset did not return a number: '$offset'" >&2; exit 1 ;;
esac
"$tools/unsquashfs" -q -no-xattrs -d squashfs-root -o "$offset" meld.AppImage >/dev/null

# AppRun is the format's fixed entry point; it execs "$APPDIR/bin/<name>",
# whose name upstream could change. bin/<name> is a script that sets
# environment variables and execs "$DIR/<path>", relative to bin/. Follow
# that chain to the program, so a changed layout fails the update check
# instead of shipping an app that can't start.
[ -f squashfs-root/AppRun ] || { echo "AppRun missing from the AppImage" >&2; exit 1; }
name="$(sed -n 's|^exec "\$APPDIR/bin/\([^"/]*\)".*|\1|p' squashfs-root/AppRun | head -n1)"
[ -n "$name" ] || { echo "could not read the launcher name from AppRun" >&2; exit 1; }
launcher="squashfs-root/bin/$name"
[ -x "$launcher" ] || { echo "launcher bin/$name from AppRun not executable" >&2; exit 1; }
target="$(sed -n 's|^exec "\$DIR/\([^"]*\)".*|\1|p' "$launcher" | tail -n1)"
[ -n "$target" ] || { echo "could not read the program bin/$name starts" >&2; exit 1; }
[ -f "squashfs-root/bin/$target" ] && [ -x "squashfs-root/bin/$target" ] \
    || { echo "program bin/$target from bin/$name not executable" >&2; exit 1; }

mv squashfs-root meld
rm -rf appimage-tools meld.AppImage appimage-tools.tar.xz
