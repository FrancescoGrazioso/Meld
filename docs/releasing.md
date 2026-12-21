# Releasing

Meld has two workflows that build packages: [`tester-build.yml`](../.github/workflows/tester-build.yml), for the builds handed to testers, and [`release.yml`](../.github/workflows/release.yml), for a release. Both call the `reusable-*` packaging workflows, which are upstream's, adapted to GitHub's own runners and to Meld's names. Package names and download channels are in [installation](install/README.md#get-the-package).

Change `appVersion` in `gradle.properties` and `versionCode` in `androidApp/build.gradle.kts` only with release authorization. `versionCode` must be above the one of the previous release, or Android refuses the update.

## Tester builds

A commit pushed to the working branch with `[build]` in its message builds the signed release APK and the Windows ZIP as workflow artifacts. `[build-all]`, or a manual run with **all-platforms**, adds the Linux AppImages, the macOS DMGs, the iOS IPA and a check of the Windows installer. Artifacts are kept for a few days and are not a release: nothing updates to them. One platform can be built alone, to spare the runners of the others while it is being fixed: the **only** choice of a manual run, or `[build-android]`, `[build-windows]`, `[build-linux]`, `[build-macos]` or `[build-ios]` in the commit message.

Before creating staging or starting platform builds, releases query GitHub for the applicable Android, desktop, iOS and repository jobs in CI. The gate uses the same path rules as PR verification, and accepts scheduled, pushed or dispatched CI runs on main or the release tag. It requires successful, completed GitHub Actions check runs from the expected main-branch workflows. A successful workflow with a skipped required job is insufficient. Android verification must include the debug checks, not just release APK assembly. A failed CI run blocks reuse even if the last commit did not touch that platform, because one push can contain several commits.

The gate first tries the release revision, then each metadata-equivalent ancestor through the source commit. If it cannot prove verification, it fails before packaging. It does not start a second test matrix or wait for another run. Finish or rerun verification, then retry the failed release run. Pushes to main start no CI, so a release usually needs a run dispatched on its tag, such as `gh workflow run ci.yml --ref v14.1.0`, unless the daily run already covered its source commit. The gate trusts runs on main and on the release tag, the same code the release builds. To verify the current main revision explicitly, run the needed commands below and wait for success.

```bash
gh workflow run ci.yml --ref main
```

Once the gate passes, release jobs build, sign and upload. They skip unit tests, lint, JVM launch smoke tests, verification-only Gradle dependencies and the duplicate iOS simulator job. They still inspect archive versions and native architectures and verify APK signatures. `metrolist.verifyPackaging=false` removes the Gradle verification dependencies only in these gated jobs; normal builds keep them. Manual package dispatches keep final distributable inspection. `build-desktop.yml` with `windows-manager=true` builds the pinned Windows installers for x64 and ARM64 and tests each against its architecture's portable ZIP, including install, repair and uninstall. Run it when changing installer or payload behavior. Stable releases run the same installer tests against the native Windows x64 ZIP and the Windows ARM64 ZIP before publishing, and the native Linux x64 and Windows x64 jobs run the strict launch smoke. See [release verification gate](build-performance.md#release-verification-gate) for where skipped checks run.

The prepare jobs have read-only Actions and checks permissions for this gate. Release credentials stay in the platform and publication jobs. Credential-bearing Gradle configuration caches are never persisted.

## Native desktop builds

Stable releases and nightly prereleases ship Linux x64 and Windows x64 as native images. Linux ARM64, Windows ARM64 and both macOS packages stay on the JVM. The release renames the native packages to the existing stable asset names, `Metrolist-Desktop-windows.zip` and `metrolist-desktop-linux-x64-<version>.AppImage`, so the in-app updater, the Windows installer, WinGet, Homebrew, AUR and Nix recipes keep their downloads. Native release jobs upload Sentry source context under the same bundle ID as the JVM build for that OS. Dispatch `build-desktop-native.yml` to build one target as a workflow artifact. See [Native Image](desktop-native-image.md#targets) for pinned builders, strict smoke coverage and rollback criteria.

Release and nightly AppImages embed `gh-releases-zsync` update information for AppImageUpdate. Stable AppImages point at the latest stable release's `metrolist-desktop-linux-<arch>-*.AppImage.zsync`, and the nightly points at `Metrolist-Desktop-linux-x64.AppImage.zsync` on the `nightly` prerelease. The owner and repository come from the workflow's repository, so forks point at their own releases. Publication runs `zsyncmake` after the assets get their final names and uploads each `.zsync` beside its AppImage. appimagetool's own `.zsync` names the pre-rename file, so the build deletes it.

## Windows test signing

Run [Build Desktop](../.github/workflows/build-desktop.yml) with `windows-test-signing` enabled on a trusted branch with a numeric `appVersion`. This dispatch uses GitHub-hosted runners and the repository secret `SIGNPATH_API_TOKEN`. It leaves stable and nightly releases unchanged.

The x64 signing build uses the same checked-in Native Image metadata as release tags and runs the strict packaged launch checks. Use the native tester dispatch to collect an extra JVM startup trace on an interactive Windows runner.

The `metrolist` project uses the `test-signing` policy. The `windows-binaries` configuration signs the x64 installer and both architectures of the launcher and login helper. The [packaging script](../scripts/build_windows_signing.ps1) checks the test certificate, updates the helper checksums and builds the portable ZIPs. It then builds a separate test MSIX identity for x64 and ARM64. The `windows-msix` configuration signs the combined bundle. When replacing the test certificate, verify its thumbprint in SignPath and update the pin in the script.

The run summary links both signing requests. The `windows-test-signed` artifact contains the installer, two ZIPs, the bundle and SHA256SUMS for four days. The test certificate is self-signed. Never publish these files as releases. The installer targets the corresponding GitHub release, so use the ZIPs or bundle to exercise the test-signed apps.

To install the MSIX bundle, use a disposable Windows VM. CI trusts the test certificate only on its runner.

1. In SignPath, open **Certificates**, select the Metrolist test certificate and download the public X.509 certificate as a `.cer` file.
2. Open the certificate and compare **Details > Thumbprint** with `$thumbprint` in the packaging script at the commit that built the bundle. Stop if they differ.
3. Choose **Install Certificate > Local Machine** and select [Trusted People](https://learn.microsoft.com/en-us/windows/msix/package/create-certificate-package-signing) as the store. This requires administrator access and affects every user in the VM. Open the `.msixbundle` to install it.
4. After testing, discard the VM or uninstall Metrolist Test and use `certlm.msc` to remove the certificate you added from **Trusted People > Certificates**. Check the thumbprint again before removing it.

## Nightly prereleases

[`nightly.yml`](../.github/workflows/nightly.yml) runs daily at 03:00 UTC on main. Scheduled jobs use [Blacksmith Flex scheduling](https://docs.blacksmith.sh/blacksmith-runners/flex-scheduling), so each job can wait up to 24 hours for capacity before starting. Later scheduled runs leave the active nightly running. Manual dispatches on main use standard runners and cancel the active nightly so they can start sooner. A scheduled run stops after its version job when the published nightly already targets main's head. The daily CI run checks every platform's ktlint and unit tests, without debug APK assembly or a separate desktop compile task. Scheduled Apple jobs only package; manual nightlies also run iOS simulator tests and macOS package checks. Native launch probes run on manual builds only.

All six builds must succeed before publication. The Windows installer only handles stable base versions, so while `appVersion` carries an alpha suffix the nightly skips it and publishes the other five. The `nightly` tag stays where it was first created, because moving it pushes a ref that the repository's push webhooks announce as a new commit. The release's `target_commitish` records the built commit for update checks instead, and the "Metrolist Nightly" prerelease replaces its assets with exactly one signed Android release APK, one native Linux x64 AppImage, one native Windows x64 portable ZIP, one Windows x64 installer for that ZIP, one JVM macOS arm64 DMG and one ad-hoc signed iOS IPA. The assets have fixed names without a version, so `https://github.com/MetrolistGroup/Metrolist/releases/download/nightly/<name>` always points at the latest nightly: `Metrolist.apk`, `Metrolist-Desktop-linux-x64.AppImage` with its `Metrolist-Desktop-linux-x64.AppImage.zsync`, `Metrolist-Desktop-windows.zip`, `Metrolist-Installer-windows-x64.exe`, `Metrolist-Desktop-macos-arm64.dmg` and `Metrolist.ipa`. Sign the IPA for your device before installation. The release notes and the app show the version. Publication keeps the release in draft while replacing assets, then publishes it as a prerelease without marking it latest. A failed publication can leave a draft; rerun the workflow to finish it.

Notes link the built commit and cover two ranges: first-parent commits since the previous nightly, read back from the commit its published notes link, and since the latest stable release's publish date. Release tags need not be ancestors of main after a history rewrite, hence the date. A read-only job lists up to 50 commit subjects and short hashes per range. Nightly builds override `appVersion` with the commit as semver build metadata, such as `14.0.0+abc1234`, so the app and release notes show the exact commit. Build metadata keeps update checks treating a nightly as equal to its base release, where a `-suffix` would mark it older and offer the stable release as an update. The reusable Android, native desktop, macOS and iOS workflows take this through their `app-version` input, which sets `ORG_GRADLE_PROJECT_appVersion`. The iOS version helper reads that override too and strips prerelease and build metadata for Apple's numeric bundle version fields; the shared app version retains the full nightly value. Android uses the same signing, Last.fm and Lyprio secrets as stable releases; signing must be available to scheduled runs. Signing secrets stay in the Android job. Android nightlies omit the Sentry SDK and use the same no-op reporters as the FOSS build. Nightlies do not send Sentry reports, offer Sentry consent, or upload or finalize Sentry releases. Saved reporting consent is preserved for stable releases. Native build evidence remains a workflow artifact.

Apps on the nightly update channel, the default for nightly builds and a switch in Updates settings, read the nightly from the same hourly release list request. A nightly counts as new when its platform asset's SHA-256 digest differs from the one the app last confirmed as installed; a nightly built from the running commit confirms its digest. If the nightly is rebuilt between the check and the Android download, the package no longer matches the cached size or digest; the app then fetches the nightly release again and retries once with its current digest. The signing-key check still applies. After a crash, Android and desktop also offer the nightly on the stable channel when no newer release exists. A registered Windows x64 installation downloads `Metrolist-Installer-windows-x64.exe` and updates in place, as it does for stable releases. It only launches the installer whose digest it offered, so a nightly published after the offer fails that install until the next check offers the new build. The installer is bound to its nightly's version, so if a newer nightly replaced the package before it runs, it stops and asks for the current installer. Other desktop installations open the platform's nightly download.

## Stable releases

`release.yml` runs on a `vMAJOR.MINOR.PATCH` tag, which must equal `appVersion`. It builds every package and gathers them in a **draft** release. It never publishes: publishing is what makes the installed apps offer the update, and it is done by hand after the draft has been looked at.

1. Run the [checks](checks.md) that apply and try the build on real devices before tagging.
2. The Android job signs with the repository's keystore secrets and checks the APK with `apksigner`. `Meld-with-Google-Cast.apk` is a copy of `Meld.apk` under the name Meld 0.8 and earlier update from.
3. Android and the Windows ZIP must succeed. The Windows installer, Linux, macOS and iOS are attached when their job succeeds, and one of them failing does not hold the release back; the draft's summary says which are there.
4. `SHA256SUMS` covers every attached file.
5. A rerun refreshes a draft and refuses to touch a release that is already published.

The Android workflow runs `zipalign -z 4` on the unsigned standard APK before signing it with `apksigner`. For FOSS, CI builds the unsigned APK on the runner, then `scripts/fdroid_rebuild.sh` builds the same commit again with `fdroid build` in F-Droid's current buildserver image. The second build uses Debian's JDK and F-Droid's Gradle launcher, SDK manager, source scanner and APK scanner. CI prints both SHA-256 hashes and requires a byte match before signing with `apksigner`. After signing, `scripts/verify_fdroid_signature.sh` copies the signature onto F-Droid's rebuild with fdroidserver's own code and verifies it. `apksigner` needs `--alignment-preserved true`: from build-tools 35 it otherwise realigns entries and that verification fails even when the unsigned APKs match. FOSS skips recompression.

The `foss` product flavor is the free build: no Sentry, no in-app updater, no install permission and no Lyprio credentials. Onboarding and settings omit crash reporting. F-Droid builds it with `gradle: [foss]`, and stable releases publish it as `Metrolist-foss.apk`, built with `:androidApp:assembleFossRelease`. Its Last.fm API key and shared secret come only from the committed `lastfm.properties`; FOSS builds never use CI, environment or `local.properties` overrides, so F-Droid can reproduce the same APK. Standard release and desktop builds may still use Last.fm overrides, but keep them identical to the committed values. Gradle generates one shared `BuildConfig` per invocation. When the task graph includes FOSS compilation, every target in that invocation uses the committed Last.fm values and omits Lyprio. FOSS and standard builds share one `appVersion`. Build the standard release separately to keep its overrides.

Use Temurin 25 as described in [Development](development.md#set-up-a-checkout). Android-only builds accept any JDK 25 vendor that meets the minimum Java version. Desktop packaging requires Temurin or, on Windows ARM64, Microsoft OpenJDK. Requests that name a FOSS task disable Sentry plugin telemetry and Develocity build scan publication, even on CI.

The recipe in `scripts/fdroid_rebuild.sh` must match the build block of `metadata/com.metrolist.music.yml` in fdroiddata. It needs no source patches. Set `submodules: true` for Metroproto and libopus, install `openjdk-25-jdk-headless` with `sudo`, set `ndk: 30.0.16248370` and run `sdkmanager 'cmake;4.1.2'` in `prebuild` for the libopus build. Add `shared/src/jvmSharedTest/resources/glyphmind/mandarin.bin` to `rm` before scanning. This [dictionary fixture](test-fixtures.md#glyphmind-dictionary-downloads) is only used by JVM tests.

For a signed FOSS APK without publishing a release, dispatch `gh workflow run build-android.yml --ref <branch> -f variant=foss`. Download `Metrolist-foss.apk` from the run's `android-build` artifact.

`buildOpusJni` strips libopus with the pinned NDK's linker. APK packaging must preserve those bytes: a second, optional NDK strip rewrites the ELF section-name table, which caused the v14.1.0 reproducibility failure. `keepDebugSymbols` excludes libopus from that second pass; the library already has no debug symbols.

For unsigned rebuilds, unset `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` first; the `foss` variant uses the release build type, so it is signed with the same configuration when these variables are set.

To check reproducibility against F-Droid's setup, run `scripts/fdroid_rebuild.sh` with the `docker run` command in its header on a pushed commit and pass its APK and the one CI signed from the same commit to `scripts/verify_fdroid_signature.sh` in that image. F-Droid makes the same check before it publishes our signed APK. `check apk` in fdroiddata also rejects extra signing blocks, so keep `dependenciesInfo.includeInApk` off.

To check without Docker, build the same committed source in two fresh recursive clones with `./gradlew clean assembleFossRelease --no-build-cache --no-configuration-cache --no-daemon`. Use separate Gradle user homes and the pinned toolchains; FOSS reads Last.fm constants from `lastfm.properties`, so no CI or local credential setup is needed. Compare the unsigned APKs with `sha256sum` and `cmp`. To compare a signed APK with an unsigned rebuild, use IzzyOnDroid's [signature verification procedure](https://izzyondroid.org/docs/reproducibleBuilds/DebugFailedRBs/); matching extracted files alone does not prove that the APK can reproduce the signature.

1. Run the affected [checks](checks.md) before tagging.
2. Supply Android signing, Last.fm and Lyprio credentials. The workflow checks the APK with `apksigner`.
3. Let platform jobs produce Android, desktop, the pinned x64 and ARM64 Windows manager installers and unsigned iOS packages.
4. Publication validates expected assets and checksums in a draft, then publishes. A rerun cannot modify a published release; it succeeds only when all expected assets already exist.
5. Sentry finalization and intermediate-artifact cleanup run after successful publication. Failures keep artifacts for retry within their retention period.

The standard Android release build uploads its R8 mapping to Sentry to restore source line numbers in crash reports. The Android workflow artifact contains only the APK. Redacted crash traces still include the R8 map identifier.

- **iOS.** The optimizing link of the release Kotlin framework runs out of memory there, so the IPA is built with `unoptimized-framework: true`: the workflow sets the Gradle property `meld.ios.unoptimizedRelease`, and the release framework is linked without the optimization passes. It is the same app, slower in its Kotlin code. Asking for the debug framework instead does not work: the Gradle run that Xcode starts picks debug or release by the name of Xcode's configuration alone, and an archive is always Release. An IPA with the optimized framework has to be built on a Mac, with `scripts/build_ios.sh --ipa`.
- **macOS.** Both architectures package on Apple Silicon; the x64 runtime tools run under Rosetta. The packages are unsigned and unnotarized. See [manual package verification](desktop.md#macos-package-verification).

The IPA is signed ad hoc with the entitlements of the app and of its widget, so that a sideloading tool, which re-signs with the entitlements the binaries declare, keeps the app group the two share; testers sign it with their own tool.

## Release notes

When `docs/changelog.md` has a `---vX.Y.Z` entry for the version, `.github/scripts/parse_changelog.sh` extracts it for the draft. Otherwise GitHub generates the notes from the commits, and they are edited in the draft before publishing. `docs/changelog.md` is upstream's changelog and carries Metrolist's versions; Meld's notes live in its releases.

`fastlane/metadata/android/` is upstream's store metadata, kept for the day Meld is submitted to a store that reads it. Its per-version notes follow Metrolist's `versionCode`, not Meld's.

## Crash reports and symbols

Builds carry the Sentry DSN from the repository's secrets; without it the app sends nothing. On Android and desktop only Meld's own events are sent (`sendOnlyMeldToSentry`): a problem Meld handled and reported, a crash or a hang with `com.meld` on the stack, a playback error on a song still filed under a Spotify id. Upstream's own crashes, hangs, playback errors and playback logs are dropped on the device, because they are for upstream's developers and they use up the month's allowance; sessions still go, so the crash-free rate of a release stays visible. iOS cannot tell the two apart on the device and still sends everything. Debug files go to the organisation and project named by the repository variables `SENTRY_ORG` and `SENTRY_PROJECT`, and only when a packaging workflow is called with `upload-sentry: true`, which neither workflow does today. Android release builds keep class and method names and optimize line numbers: restore them with the `Meld-mapping.txt` of the same build.

## Spotify hashes

[`spotify-hash-check.yml`](../.github/workflows/spotify-hash-check.yml) is not part of a release, and a release does not depend on it: once a day it reads the persisted-query hashes of Spotify's web player and publishes them on GitHub Pages as `spotify-gql-hashes-v2.json`, where the app looks when Spotify refuses a hash it was built with. A schedule runs only on the default branch.

## Nightly prereleases

Meld has none. The app's nightly update channel, which is upstream's, finds no `nightly` release in this repository and stays on stable releases.

## Reuse verification

Upstream's releases reuse the verification of an earlier CI run through a gate. Meld's do not: `ci.yml` runs Meld's own tests on every push, and the packaging jobs of a release run with `run-verification: false`, except the Windows installer, which is always tried against the packaged ZIP.
