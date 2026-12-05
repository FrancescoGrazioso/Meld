# Install Metrolist

Choose your platform: [Android](android.md), [iOS and iPadOS](ios.md), [Windows](windows.md), [macOS](macos.md), or [Linux](linux.md).

## Get the package

Meld is distributed from one place: its [GitHub releases](https://github.com/FrancescoGrazioso/Meld/releases). It is not in any app store, and no package manager carries it yet. A package of Metrolist, the app Meld is built on, installs Metrolist and not Meld, whatever store or repository it comes from.

The [release workflow](../../.github/workflows/release.yml) defines these packages. `VERSION` below means the version in the download's filename.

| Platform | Release asset |
| --- | --- |
| Android | `Meld.apk` |
| iOS | `Meld.ipa` |
| Windows x64 | `meld-installer-windows-x64-VERSION.exe`, `Meld-Desktop-Windows.zip`, `metrolist-installer-windows-arm64-VERSION.exe` |
| macOS | `meld-desktop-macos-arm64-VERSION.dmg`, `meld-desktop-macos-x64-VERSION.dmg` |
| Linux | `meld-desktop-linux-x64-VERSION.AppImage`, `meld-desktop-linux-arm64-VERSION.AppImage` |

Android and the Windows ZIP are in every release. The Windows installer, the Linux, macOS and iOS packages are added when their build succeeds, so a release can be without one of them. `Meld-with-Google-Cast.apk` is the same file as `Meld.apk`, kept under the name that Meld 0.8 and earlier update from.

There is no Windows ARM64 package, and no MSI, DEB, RPM or Flatpak. The repository keeps recipes for WinGet, Homebrew, the AUR, Nix and Flatpak that nobody publishes yet; see [distribution](../distribution.md).

## Verify a download

Download `SHA256SUMS` from the same release. Calculate the package's SHA-256 digest before opening it. Enter the full path when prompted.

On Linux:

```sh
printf 'Downloaded file path: '
read -r package
sha256sum -- "$package"
```

On macOS:

```sh
printf 'Downloaded file path: '
read -r package
shasum -a 256 -- "$package"
```

On Windows, use PowerShell:

```powershell
$package = Read-Host 'Downloaded file path'
Get-FileHash -Algorithm SHA256 -LiteralPath $package
```

Compare all 64 hexadecimal characters with the matching entry in the checksum file. Letter case does not matter.

A mismatch means you should download the file again. Do not install a mismatched file. A checksum confirms that the file matches the published copy; it is not a code-signing certificate.

For Android or iOS, you can verify the APK or IPA on a computer before transferring it unchanged to the device. After installation, check the version in Meld's settings, open a song and confirm audible playback. Platform guides add checks for login and signing.

## Before updating or uninstalling

Export a backup from Meld's settings and keep it outside the installation directory or mobile app storage. Keep downloaded music separately if you need it. Do not assume a backup includes every downloaded audio file.

Use the same platform, architecture and installation method for updates. Avoid downgrading a database created by a newer version; see [downgrade safety](../crash-recovery.md). Uninstalling a mobile app deletes its local data. Removing a desktop application can leave settings, credentials, caches and downloaded music behind.

Meld and Metrolist can be installed side by side: each has its own app ID, its own data and its own sign-ins.

If installation or startup still fails, include the package filename, app version, OS version, CPU architecture and exact error in a report to the [issue tracker](https://github.com/FrancescoGrazioso/Meld/issues). For desktop failures, collect the [application log](../desktop.md#logs-and-profiling). Remove account details and tokens before sharing logs.
