---
name: publish-release
description: Bump the monotonic personal release revision, run tests and signed basicRelease build, verify the locked SHA-256 signing fingerprint, tag solace-v<upstreamVersion>-r<N>, push to origin personal, and publish both signed APKs to GitHub Releases.
---

# Publish Personal Release Skill (`publish-release`)

Use this procedure whenever the user invokes `/publish-release` or asks to publish a new downloadable GitHub Release of Solace Weather on `solace-01/breezy-weather`.

## Locked Release Identity
- **Branch**: `personal` (never `main`)
- **Repository**: `solace-01/breezy-weather`
- **Package ID**: `io.solace.weather`
- **Locked Signing SHA-256**: `63628743d08b990fa72ce557f0268037fb94e3a2f82e9a635f6d07ec40892af3`
- **Never commit** `keystore.properties`, `*.jks`, `*.keystore`, `*.apk`, or `local.properties`.

## Steps
1. **Verify branch & clean tree**:
   - Confirm `git branch --show-current` is `personal` and `git status --porcelain` is clean (if uncommitted changes exist, ask whether to commit them first).
   - Confirm `keystore.properties` and `app/personal-release.jks` exist locally and are gitignored (`git check-ignore -v keystore.properties app/personal-release.jks`). Never print passwords.
2. **Verify GitHub CLI authentication**:
   - Run `gh auth status`. If not authenticated, stop and give the user `gh auth login --web --git-protocol https` and wait for confirmation.
3. **Compute the next monotonic release tag & revision**:
   - Read upstream `versionName` (e.g. `6.2.3`) and `versionCode` (e.g. `60203`) from `app/build.gradle.kts`.
   - Read `personal.releaseRevision` from `personal-release.properties`.
   - Check existing `solace-v<upstreamVersion>-r*` tags (`git tag -l "solace-v*"`).
   - Set `personal.releaseRevision` in `personal-release.properties` to the next unused integer (`1` if upstream bumped `versionName`/`versionCode`, otherwise `previous + 1`) so Android `versionCode = (upstreamVersionCode * 100) + revision` strictly increases for smooth in-place phone updates.
4. **Verify tests & build signed release APKs**:
   - Run `.\gradlew.bat testBasicDebugUnitTest`
   - Run `.\gradlew.bat assembleBasicDebug`
   - Run `.\gradlew.bat assembleBasicRelease`
   - On errors, inspect only the last 60 lines (`| Select-Object -Last 60`).
5. **Verify exact APK signing fingerprint**:
   - Run `apksigner verify --print-certs` on BOTH:
     - `app/build/outputs/apk/basic/release/app-basic-arm64-v8a-release.apk`
     - `app/build/outputs/apk/basic/release/app-basic-universal-release.apk`
   - Confirm BOTH match the locked SHA-256 digest `63628743d08b990fa72ce557f0268037fb94e3a2f82e9a635f6d07ec40892af3`. If not, abort immediately!
6. **Commit, tag, and push**:
   - Verify `git status` shows NO `.jks`, `keystore.properties`, `.apk`, or secret files.
   - Commit the updated `personal-release.properties` on `personal` (e.g. `release(personal): prepare solace-v<upstreamVersion>-r<N>`).
   - Create annotated tag: `git tag -a solace-v<upstreamVersion>-r<N> -m "Solace Weather v<upstreamVersion>-r<N>"`.
   - Push branch and tag: `git push origin personal` and `git push origin solace-v<upstreamVersion>-r<N>`.
7. **Publish raw `.apk` files directly to GitHub Releases (NO `.zip`)**:
   - Copy the two verified APKs to clean raw filenames under `app/build/outputs/apk/basic/release/dist/`:
     - `Solace-Weather-v<upstreamVersion>-r<N>-arm64-v8a.apk`
     - `Solace-Weather-v<upstreamVersion>-r<N>-universal.apk`
   - Draft a short, plain-English changelog summarizing commits since the last `solace-v*` tag.
   - Run `gh release create solace-v<upstreamVersion>-r<N>` pointing to `--target personal`, attaching BOTH clean raw `.apk` files directly (NOT zipped).
   - Verify via `gh release view solace-v<upstreamVersion>-r<N> --json assets` that the Release assets are direct `.apk` files.
   - (Alternatively, pushing the `solace-v*` tag or clicking **Run workflow** on `.github/workflows/personal-release.yml` builds and publishes the exact same raw `.apk` files with the locked signing key via `PERSONAL_KEYSTORE_*` or `RELEASE_KEYSTORE_*` GitHub Secrets.)
8. **Report in plain English**:
   - Summarize what changed, confirm the locked SHA-256 fingerprint (`63628743d08b990fa72ce557f0268037fb94e3a2f82e9a635f6d07ec40892af3`), `applicationId = io.solace.weather`, and new `versionCode`, and provide the clickable GitHub Release URL (`https://github.com/solace-01/breezy-weather/releases/latest`).
