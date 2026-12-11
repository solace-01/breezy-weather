---
trigger: always_on
---

# Fork Safety Rules

- **Never commit to `main`**: `main` must remain a clean mirror of `upstream/main`. Do all work on branch `personal` (or short-lived branches merged back into `personal`).
- **Never force-push without explicit approval**: Never run `git push --force` or `git push --force-with-lease` unless the user explicitly approves it first.
- **Minimal upstream footprint**: Never edit unrelated upstream files. Keep custom code in `org/breezyweather/sources/personal/...` and `org/breezyweather/personal/...`, with only 1–5 line hookups in upstream files.
- **Prevent translation merge conflicts**: Put all new custom strings in a dedicated `strings_personal.xml` resource file. Never add personal strings to upstream `res/values/strings.xml` or localized `values-*` files.
- **Keep fork identity & secrets safe**: Never enable the `breezy` distribution flag, and never commit `local.properties`, keystores, or real API keys.
