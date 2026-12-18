---
name: sync-upstream
description: Safely sync the personal Breezy Weather fork with upstream/main via fast-forward, backup tag, rebase, and debug build verification.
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
   - Preserve all personal work: `org/breezyweather/sources/personal/...`, `org/breezyweather/personal/...`, `applicationIdSuffix = ".solace"` in `app/build.gradle.kts`, `"Breezy Solace"` in `app/src/res_fork/values/strings.xml`, and `strings_personal.xml`.
   - For minor upstream hookup conflicts, keep both upstream changes and the minimal 1–5 line personal hookup, then `git rebase --continue`.
   - If a large upstream refactor causes complex conflicts, run `git rebase --abort` and explain the conflict in plain English.
7. **Verify the baseline build**:
   Run `.\gradlew.bat assembleBasicDebug` (upstream names its standard full flavor `basic`). On errors, inspect the last 60 lines (`| Select-Object -Last 60`).
8. **Report in plain English**:
   - Summarize how many upstream commits were pulled, any conflicts resolved, the backup tag name, build pass/fail status, and the exact debug APK path.
   - Do not push (and never force-push) `personal` to `origin` without explicit user approval.
   - Note: Once ready to ship a signed phone update after syncing, run `/publish-release` (`.agents/skills/publish-release/SKILL.md`) to bump `personal.releaseRevision` (resetting to `1` if upstream bumped `versionCode`), verify the locked signing fingerprint, and publish downloadable APKs to GitHub Releases.
