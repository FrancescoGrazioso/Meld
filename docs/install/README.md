# Install Lucid

Use [Lucid Releases](https://github.com/sumitsah03690-bit/Lucid/releases) for downloads. Expand **Assets** under the version you want. If no package is listed for your platform, see the [source build instructions](../../README.md#building-from-source).

| Platform | Package to look for |
| --- | --- |
| Android | APK |
| iPhone or iPad | IPA |
| Windows x64 | EXE installer or portable ZIP |
| macOS | DMG for Apple silicon (arm64) or Intel (x64) |
| Linux | AppImage for x64 or arm64 |

Check the release notes for supported devices and signing details. Some inherited build scripts still use Meld filenames. Packages from the upstream project are separate downloads.

## Verify a download

If the release includes `SHA256SUMS`, download it alongside the package. Calculate the file’s SHA-256 digest before opening it.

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

For Android or iOS, you can verify the APK or IPA on a computer before transferring it unchanged to the device. After installation, check the version in Lucid's settings, open a song and confirm audible playback.

## Before updating or uninstalling

Export a backup from Lucid's settings and keep it outside the installation directory or mobile app storage. Keep downloaded music separately if you need it. Do not assume a backup includes every downloaded audio file.

Use the same platform, architecture and installation method for updates. Avoid downgrading a database created by a newer version; see [downgrade safety](../crash-recovery.md). Uninstalling a mobile app deletes its local data. Removing a desktop application can leave settings, credentials, caches and downloaded music behind.
