# Releasing

Meld has two workflows that build packages: [`tester-build.yml`](../.github/workflows/tester-build.yml), for the builds handed to testers, and [`release.yml`](../.github/workflows/release.yml), for a release. Both call the `reusable-*` packaging workflows, which are upstream's, adapted to GitHub's own runners and to Meld's names. Package names and download channels are in [installation](install/README.md#get-the-package).

Change `appVersion` in `gradle.properties` and `versionCode` in `androidApp/build.gradle.kts` only with release authorization. `versionCode` must be above the one of the previous release, or Android refuses the update.

## Tester builds

A commit pushed to the working branch with `[build]` in its message builds the signed release APK and the Windows ZIP as workflow artifacts. `[build-all]`, or a manual run with **all-platforms**, adds the Linux AppImages, the macOS DMGs, the iOS IPA and a check of the Windows installer. Artifacts are kept for a few days and are not a release: nothing updates to them. One platform can be built alone, to spare the runners of the others while it is being fixed: the **only** choice of a manual run, or `[build-android]`, `[build-windows]`, `[build-linux]`, `[build-macos]` or `[build-ios]` in the commit message.

Only the pipeline signs. A local build has no signing key, and an APK signed with another key does not install over a tester's copy.

## Stable releases

`release.yml` runs on a `vMAJOR.MINOR.PATCH` tag, which must equal `appVersion`. It builds every package and gathers them in a **draft** release. It never publishes: publishing is what makes the installed apps offer the update, and it is done by hand after the draft has been looked at.

1. Run the [checks](checks.md) that apply and try the build on real devices before tagging.
2. The Android job signs with the repository's keystore secrets and checks the APK with `apksigner`. `Meld-with-Google-Cast.apk` is a copy of `Meld.apk` under the name Meld 0.8 and earlier update from.
3. Android and the Windows ZIP must succeed. The Windows installer, Linux, macOS and iOS are attached when their job succeeds, and one of them failing does not hold the release back; the draft's summary says which are there.
4. `SHA256SUMS` covers every attached file.
5. A rerun refreshes a draft and refuses to touch a release that is already published.

The Windows installer is bound to the release it is built in; see [distribution](distribution.md#windows-installer). The desktop app updates itself through it only from a published, stable release.

### Apple packages

GitHub's own macOS runners are smaller than the ones upstream builds on, and two things follow.

- **iOS.** The optimizing link of the release Kotlin framework runs out of memory there, so the IPA is built with `unoptimized-framework: true`: the workflow sets the Gradle property `meld.ios.unoptimizedRelease`, and the release framework is linked without the optimization passes. It is the same app, slower in its Kotlin code. Asking for the debug framework instead does not work: the Gradle run that Xcode starts picks debug or release by the name of Xcode's configuration alone, and an archive is always Release. An IPA with the optimized framework has to be built on a Mac, with `scripts/build_ios.sh --ipa`.
- **macOS.** Both architectures package on Apple Silicon; the x64 runtime tools run under Rosetta. The packages are unsigned and unnotarized. See [manual package verification](desktop.md#macos-package-verification).

The IPA is signed ad hoc with the entitlements of the app and of its widget, so that a sideloading tool, which re-signs with the entitlements the binaries declare, keeps the app group the two share; testers sign it with their own tool.

### The IPA from Codemagic

The iOS code needs Xcode 27, GitHub has it on one image only (`xcode-27`), and on some days no runner is assigned to it for hours. [`codemagic.yaml`](../codemagic.yaml) builds the same IPA on [Codemagic](https://codemagic.io), with the same steps and the same `unoptimized-framework` setting, and attaches it to the draft of its version. It is a second way, not a replacement: the iOS job of the two workflows stays, and whichever IPA arrives is the one in the draft.

- **Starting it.** In Codemagic, **Start new build** and the workflow **iOS IPA**. **Build tag** builds a release's own source and attaches the IPA to the draft of that tag; the tag must contain `codemagic.yaml`. **Build branch** builds the branch and leaves the IPA in the build's artifacts on Codemagic, which is how a tester IPA is taken from there. A branch build attaches to a draft only when `MELD_ATTACH_BRANCH_BUILD_TO` in `codemagic.yaml` names the tag of the branch's `appVersion`: for a release whose tag cannot build the IPA and whose fix is on the branch, as 1.1.0 was. A `vMAJOR.MINOR.PATCH` tag starts a build by itself only when the repository has a Codemagic webhook.
- **What it does to the release.** It attaches `Meld.ipa` to the draft and adds its line to `SHA256SUMS`. When the draft does not exist yet it creates it, as `release.yml` would. It leaves a published release alone. A rerun of `release.yml` whose own iOS job gave no IPA keeps the one in the draft.
- **A tag that is moved.** The draft keeps the IPA of the old commit until a new build replaces it: delete `Meld.ipa` from the draft when a tag is moved.
- **Setup.** A personal Codemagic account with this repository added, and a variable group `meld_release` with `LASTFM_API_KEY`, `LASTFM_SECRET` and `SENTRY_DSN`, the values of the repository's secrets, and `GITHUB_TOKEN`, a fine-grained token for this repository alone with read and write access to its contents. All four marked secret.
- **Limits.** A personal account has 250 free minutes a month on the Mac this workflow asks for, and none on a team account. A build is cut at 60 minutes.
- **Webhook.** Codemagic reads `codemagic.yaml` from the branch that is built, a pull request's included, and its documentation does not say whether a pull request from a fork reaches the secrets. A webhook for this repository must therefore send pushes and tag creations only, not pull requests.

Codemagic's own clone tries every submodule and fails on the private `notes` one, shown as a failed step, but the build goes on and the workflow checks out the two it needs. A build waits for a free Mac, fifteen to twenty minutes each time on 29 December; waiting uses no minutes. The first whole build took 39 minutes, 32 of them in the Kotlin framework, a step that took 13 in the build before it: with 250 minutes a month that is about six builds, so a branch build is for checking that iOS still builds after a rebase and for a release, not for every change.

## Release notes

Every release's notes end with the lines in `.github/release-footer.md`: where to support the project and where its Discord server is. The workflow adds them to notes taken from the changelog; notes written by hand in the draft get them pasted in. The app shows the notes after an update, so the two links reach everyone who updates.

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
