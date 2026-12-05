# Install on Windows

## Requirements and download

Use Windows 10 or later on x64. Take the installer, `meld-installer-windows-x64-VERSION.exe`, or the portable `Meld-Desktop-Windows.zip`, from [Meld's releases](README.md#get-the-package). Both carry everything the app runs on; no Java installation is needed. Login requires Microsoft Edge WebView2 Runtime, which Windows 11 and updated Windows 10 already have.

Choose the installer unless you want a copy that lives in one folder: only an installed copy updates itself from the app's settings.

Meld is not on WinGet or Scoop. The `metrolist` packages there install Metrolist.

## Install with the installer

1. [Verify the checksum](README.md#verify-a-download).
2. Run the installer. It needs no administrator rights: it installs for your user into `%LOCALAPPDATA%\Programs\Meld`, downloads the app from the same release, adds a Start Menu shortcut and, if you tick it, a desktop one.
3. Launch Meld and check playback and login.
4. Restart and confirm that saved credentials return.

Windows SmartScreen can stop the installer because it is not signed. Use **More info → Run anyway** only after the checksum matches.

`meld-installer-windows-x64-VERSION.exe install --silent` installs without a window; `--launch=false` keeps Meld from starting afterwards.

## Use the portable ZIP

1. [Verify the checksum](README.md#verify-a-download).
2. Extract the complete ZIP to a directory you can write to, and keep the runtime and helper files with `Meld.exe`.
3. To keep settings, the library and caches in a `.meld` folder beside `Meld.exe`, create an empty `portable.txt` next to it now, before the first launch. See [portable mode](../desktop.md#portable-mode). Without it the data goes to your user profile, as for an installed copy.
4. Launch `Meld.exe`.

A portable ZIP does not register an installed application or a Start Menu entry.

## Update and uninstall

Back up first.

- **Installed copy:** Settings > Updates installs a stable release in place and restarts Meld; it downloads the new installer, checks it against the release's digest and hands over to it. Running a newer installer by hand does the same. Settings, the library and sign-ins are kept.
- **Portable copy:** the app tells you when a release is out and opens its page. Quit, extract the new ZIP and replace the directory. In portable mode, copy `portable.txt` and the `.meld` folder into the new directory before launching it; otherwise the new copy uses the user profile instead. See [desktop updates](../desktop.md#updates-and-restore).

Uninstall an installed copy through Windows Settings > Apps. That removes the application and its shortcuts and leaves your data; to remove the data too, run `MeldManager.exe uninstall --purge-data` from `%LOCALAPPDATA%\Programs\Meld\manager`. For a portable copy, delete the extracted directory and shortcuts. Sign out first if you want saved credentials gone.

## Common problems

Confirm the source and checksum before allowing a blocked download. Do not disable Windows security globally. For failed login, check WebView2 Runtime and the bundled helper. If the installer stops, its log is `%LOCALAPPDATA%\Meld\Manager\manager.log`. Include that and the [desktop log](../desktop.md#logs-and-profiling) in a failure report.
