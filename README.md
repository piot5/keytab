# KeyTab

Mobile IDE built as an Android keyboard (IME): file manager, editor, snippets and offline word prediction — everything runs locally on your device.

[![CI](https://github.com/piot5/keytab/actions/workflows/ci.yml/badge.svg)](https://github.com/piot5/keytab/actions/workflows/ci.yml)
[![Latest release](https://badgen.net/github/release/piot5/keytab)](https://github.com/piot5/keytab/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/piot5/keytab/total?label=downloads)](https://github.com/piot5/keytab/releases)
[![F-Droid](https://img.shields.io/badge/f--droid-com.piotv.keytab-633?logo=f-droid&logoColor=white)](https://f-droid.org/en/packages/com.piotv.keytab/)
[![Platform](https://img.shields.io/badge/platform-Android%207%2B%20%28API%2024%2B%29-3ddc84?logo=android&logoColor=white)](https://developer.android.com)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![Sponsor](https://img.shields.io/badge/sponsor-GitHub%20Sponsors-db2777?logo=githubsponsors&logoColor=white)](https://github.com/sponsors/piot5)

## Download & Installation

**GitHub Releases:** every tagged release (`v*`) is built and published automatically by CI as a signed APK with SHA-256 checksums.  
→ [Latest APK](https://github.com/piot5/keytab/releases/latest)

**F-Droid:** [com.piotv.keytab](https://f-droid.org/en/packages/com.piotv.keytab/) — live since 2026-10-25. The store pin follows the newest tag (`AutoUpdateMode: Version` + `UpdateCheckMode: Tags` in `fdroiddata`), so the store page can lag a release by a review round. Release history: [CHANGELOG.md](CHANGELOG.md).

**Install:**

1. Open the APK in a file manager (allow "install unknown apps").
2. Enable KeyTab in *Settings → System → Languages & input → On-screen keyboard*.
3. Switch to KeyTab in any text field.

Release history lives in **[CHANGELOG.md](CHANGELOG.md)**.

## Screenshots

Real captures from the running app on a device (not mockups), taken 2026-09-29:

| Light theme (QWERTZ, de) | Dark theme (default) | Snippets tab |
|---|---|---|
| ![Light theme](docs/images/device/abc-light.jpg) | ![Dark theme](docs/images/device/abc-dark.jpg) | ![Snippets tab](docs/images/device/snippets.jpg) |

| Files tab | Editor tab | Clipboard |
|---|---|---|
| ![Files tab](docs/images/device/files.jpg) | ![Editor tab](docs/images/device/editor.jpg) | ![Clipboard](docs/images/device/clipboard.jpg) |

A short GIF demo of typing with suggestions: ![Demo](docs/images/device/demo.gif)

The top suggestion is rendered 2× wider than the others, the likely next key is scaled up (dynamic key sizing), and at a sentence start with no word typed the bar falls back to your last used snippets.

## What it does

KeyTab turns your keyboard into a local-first development environment:

- **File manager** — browse folders, insert paths, open files via VIEW intent.
- **Notes editor** — clipboard history (50 entries), folder-based loading.
- **Snippets** — named commands (`name = text`) in a plain-text file; tap to insert, long-press to preview.
- **Offline word prediction** — n-gram + Damerau-Levenshtein correction, no network, no data collection.
- **Swipe typing** (optional) — route-based completion.
- **Emoji catalog** — offline de/en keyword lookup.
- **Themes** — dark/light, custom colors, background images.
- **Tab key** — for Termux/SSH tab completion.

KeyTab works especially well with Termux/Ubuntu-proot: it becomes your shell launcher, file browser and snippet library in one input view.

## Supported languages

**Interface:** English (default) and German — both complete; `scripts/check_i18n.py`
keeps them in sync (CI job `docs`). **Word prediction corpora:** de, en, es, fr,
it, pt, nl — each with a 50k-frequency corpus (FrequencyWords / OpenSubtitles 2018, CC-BY-SA-4.0).

## How it is verified

Five CI jobs run on every push: `docs` (README / CHANGELOG / fastlane notes / version must agree — and a pushed tag must match the version inside its own tree; relative links in `*.md` must resolve; the launcher-icon set must match its density and size budget; every locale must carry the base strings completely), `shell` (every shell script parses under its own interpreter, and shellcheck reports no errors/warnings), `build-test` (assemble + all unit tests), `static-analysis` (Android Lint + detekt) and `coverage` (Kover gate: ≥ 70 % lines, ≥ 60 % branches; test-only debug helpers from `app/src/debug` are excluded from the measured set).

- **721 unit tests in 75 classes** (JUnit + Robolectric); measured coverage 84.7 % lines / 66.9 % branches (2026-11-29).
- **Instrumented typing test on a real device**: `sh scripts/test_on_device.sh` builds, installs (SHA-256-verified), checks the installed `versionCode`, wakes/unlocks the device, drives the real IME and restores the previous keyboard. It is deliberately **not** a CI job — the API-34 emulator is too slow to bring the IME window up, which reported environment failures as product failures.
- **Supply chain**: Gradle dependency verification by checksum (`gradle/verification-metadata.xml`) and GitHub Actions pinned to commit SHAs — see [`docs/SUPPLY_CHAIN.md`](docs/SUPPLY_CHAIN.md).

## Privacy

- No `INTERNET` permission. Nothing leaves your device.
- Minimal storage permissions, requested only on demand.
- In password fields (and when an app sets `IME_FLAG_NO_PERSONALIZED_LEARNING`), trail, swipe, suggestions, typed-word buffering and dictionary learning are suppressed; prediction state is cleared on every input-field transition.
- Clipboard items marked sensitive are never added to the persistent history. Automatic capture is restricted to the explicitly opened **CLIP** tab and is suppressed in password/sensitive fields; opening **EDITOR** never captures the clipboard.

## License

MIT. Bundled word-frequency corpora are CC-BY-SA-4.0 (see `THIRD_PARTY_NOTICES.md`).

## Contributing

Want to build from source or contribute? See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Setup as default keyboard

1. Install the APK.
2. Open **Settings → Languages & input → On-screen keyboard → Manage keyboards**.
3. Enable **KeyTab**.
4. Switch to KeyTab: tap any text field → keyboard selector → **KeyTab**.
5. Open KeyTab settings from the keyboard gear or app icon to choose language, theme, and options.

## Language switch

Inside KeyTab settings (gear icon on keyboard) choose `Language`. Available: German, English, Spanish, French, Italian, Portuguese, Dutch. The change applies immediately — no restart needed.

## Troubleshooting

| Problem | Fix |
|---|---|
| Keyboard does not appear | Enable KeyTab in **Settings → Languages & input → Manage keyboards** and select it as the input method. |
| Suggestions missing | Make sure `suggestions = true` in `keytab_config.txt` or settings. Password/sensitive fields suppress suggestions by design. |
| Swipe not working | Enable `swipe = true`. Disabled in password fields. |
| Config file not picked up | Edit via the Config button inside KeyTab so the path and permissions are correct. |
| Build fails locally | Run `sh scripts/check_docs_drift.sh` and `sh ./gradlew :app:testDebugUnitTest --offline` first. See [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md). |
