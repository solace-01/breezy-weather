---
name: sync-upstream
description: Safely sync the personal Breezy Weather fork with upstream/main via fast-forward, backup tag, rebase, version bump, signed release build, and direct GitHub Releases publishing.
---

# Sync Upstream Skill (`sync-upstream`)

Use this procedure when the user asks to sync or update their fork from upstream Breezy Weather.

## Steps
1. **Verify clean working tree**:
   Run `git status --porcelain`. If there are uncommitted changes, stop and ask the user whether to commit or stash them first.
2. **Fetch upstream**:
   Run `git fetch upstream`.
3. **Fast-forward `main` to `upstream/main`**:
   Run `git checkout main` then `git merge --ff-only upstream/main`.
   If `main` cannot fast-forward, stop and ask the user before taking destructive action.
4. **Create safety backup tag on `personal`**:
   Run `git checkout personal`.
   Create tag `backup-personal-YYYYMMDD` (using today's date; append `-2`, `-3`, etc. if that tag already exists):
   `git tag backup-personal-YYYYMMDD`
5. **Rebase `personal` onto `upstream/main`**:
   Run `git rebase upstream/main`.
6. **Handle conflicts conservatively**:
   - Preserve all personal work: `org/breezyweather/sources/personal/...`, `org/breezyweather/personal/...`, `applicationId = "io.solace.weather"` and monotonic `personal-release.properties` versionCode wiring in `app/build.gradle.kts`, `"Solace Weather"` in `app/src/res_fork/values/strings.xml`, splash colors in `app/src/res_fork/values*/colors.xml`, and `strings_personal.xml`.
   - For minor upstream hookup conflicts, keep both upstream changes and the minimal 1–5 line personal hookup, then `git rebase --continue`.
   - If a large upstream refactor causes complex conflicts, run `git rebase --abort` and explain the conflict in plain English.
7. **Auto-bump personal `versionCode` & verify tests + signed release build**:
   - Check upstream `versionName` and `versionCode` in `app/build.gradle.kts`.
   - Update `personal.releaseRevision` in `personal-release.properties`: reset to `1` if upstream bumped `versionCode`, otherwise increment by `1` so Android `versionCode = (upstreamVersionCode * 100) + personal.releaseRevision` strictly increases for seamless in-place updates.
   - Run `.\gradlew.bat testBasicDebugUnitTest`, `.\gradlew.bat assembleBasicDebug`, and `.\gradlew.bat assembleBasicRelease` (upstream names its standard full flavor `basic`). On errors, inspect the last 60 lines (`| Select-Object -Last 60`).
   - Verify the signed APKs with `apksigner verify --print-certs` match the locked signing SHA-256 `63628743d08b990fa72ce557f0268037fb94e3a2f82e9a635f6d07ec40892af3` and package ID `io.solace.weather`.
8. **Publish raw signed `.apk` directly to GitHub Releases & report in plain English**:
   - Copy the signed APKs to clean raw filenames under `app/build/outputs/apk/basic/release/dist/`:
     - `Solace-Weather-v<upstreamVersion>-r<N>-arm64-v8a.apk`
     - `Solace-Weather-v<upstreamVersion>-r<N>-universal.apk`
   - Never commit `keystore.properties`, `*.jks`, `*.apk`, or `local.properties`.
   - Summarize how many upstream commits were pulled, any conflicts resolved, the backup tag name, build/test pass status, and new `versionCode`.
   - Ask for user confirmation (or run `/publish-release` when requested) before pushing `personal` + tag `solace-v<upstreamVersion>-r<N>` to `origin` and publishing the raw `.apk` assets directly to GitHub Releases (`gh release create solace-v<upstreamVersion>-r<N> ... --target personal`, NEVER wrapped in `.zip`). Never force-push without explicit approval.
