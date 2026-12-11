# Breezy Solace (`breezy-weather` Personal Fork)

## Project Overview
- **Stack**: Kotlin, Jetpack Compose, Material 3 Expressive (`material3`), Vico charts (`vico-compose-m3`, `vico-views`), Retrofit + OkHttp + `kotlinx.serialization`, RxJava3 + Coroutines (`kotlinx-coroutines-rx3`), Hilt DI + KSP, WorkManager, Room/SQLite.
- **Flavors & Fork Identity**: Upstream names the standard full flavor `basic` (non-freenet sources) alongside `freenet`. Fork uses `applicationIdSuffix = ".solace"` in `app/build.gradle.kts` (`org.breezyweather.solace` / `.solace.debug`), brand name `"Breezy Solace"` in `app/src/res_fork/values/strings.xml`, and keeps `Config.isBreezy` disabled.

## Hard Rules
1. **Strict Package Isolation**: Place ALL new custom code under isolated packages:
   - `org/breezyweather/sources/personal/...`
   - `org/breezyweather/personal/...`
   Keep any edits in upstream files to minimal 1–5 line hookups so future `git rebase upstream/main` stays nearly conflict-free.
2. **UI Parity**: Match existing Breezy Weather Material 3 Expressive themes, color tokens, typography, and components identically.
3. **No Hardcoded Secrets**: Never hardcode API keys or tokens. Store user keys via Breezy's existing per-source preferences / `SharedPreferences` and `BuildConfig` placeholders backed by `local.properties`.
4. **Separate Strings**: Put all new UI strings in `strings_personal.xml` (never edit upstream `strings.xml` or translation files).

## Token & Tool Discipline
- Use targeted searches (`rg -n` / `grep_search` / `find_by_name`) and line-ranged reads instead of scanning broad directories or reading whole large files.
- On Gradle failures, inspect only the last 60 lines (e.g. `.\gradlew.bat assembleBasicDebug 2>&1 | Select-Object -Last 60`, or `tail -n 60`).
- Never re-read sections of `docs/personal/DATA_BLUEPRINT.md` you do not currently need.

## Build Gate & Non-Coder Output Rule
- Every phase must pass `.\gradlew.bat assembleBasicDebug` (upstream's standard full flavor is `basic`) plus relevant unit tests, and commit cleanly to branch `personal` (never `main`) before finishing.
- End every phase with:
  1. A plain-English summary of what changed.
  2. The exact built APK path.
  3. Any simple manual step the user needs to take (or confirm none is needed).
