# Project Architecture

[English](ARCHITECTURE.md) · [简体中文](ARCHITECTURE.zh-CN.md)

AirLyrics uses Kotlin for the Android app and a Rust core for online lyrics lookup, connected through JNI.

Native lyrics lookup, parsing and matching live in [`lyrics-core/`](../lyrics-core/). The [contributor guide](CONTRIBUTING.md#before-submitting-a-pr) covers building and checking the Android module.

## Android responsibilities

| Package | Responsibility |
| --- | --- |
| `app` | Dependency wiring, lifecycle, ViewModels and user operations |
| `ui` | Pages, components and UI-facing interfaces |
| `media` | Media sessions, player selection and playback state |
| `lyrics` | Lyrics lookup, import, parsing and storage |
| `floating` | Foreground service, overlay controls and rendering |
| `settings` / `displayscope` | Persistent settings / app-based visibility rules |
| `core` / `design` / `feedback` / `i18n` | Shared models, design tokens, feedback contracts and localization |

## Runtime flow

```text
Music app → media → Main UI / FloatingLyricsService
                      → LyricsRepository → Local storage / JNI → Rust providers
                      → FloatingLyricsRenderer → Overlay
```

The main UI handles user actions; the floating service follows the selected player. Stale media snapshots and lookup results are discarded. Automatic lookups cannot override an active manual search.

Imports, edits and deletions notify the UI and floating service through `LyricsChangedBroadcast`. Cross-component actions use dedicated broadcast or command objects to avoid duplicate action and extra definitions.

The updater in `app/update/` checks stable GitHub releases tagged `v<version>`. It verifies the matching `AirLyrics-v<version>.apk` before passing it to Android's installer. The About UI receives release details and actions through `AppUpdateUi`.

## Package boundaries

`scripts/architecture/policy.json` defines the allowed dependencies in this generated table:

<!-- architecture-policy:start -->
```text
core         -> (none)
design       -> core.model
displayscope -> (none)
feedback     -> (none)
settings     -> core.model, core.prefs, core.color
lyrics       -> core, apple
i18n         -> core.model, core.prefs
i18n.lyrics  -> lyrics.LyricsLookupErrorType, lyrics.LyricsLookupException, lyrics.storage.LyricsStorage
media        -> core.model, core.prefs, i18n.LocalizedServiceContext
ui           -> core.model, core.color, core.text, design, feedback.AirFeedback, i18n, apple
floating     -> core, design, displayscope, feedback, i18n, i18n.lyrics, lyrics, media, settings
app          -> core, design, displayscope, feedback, i18n, i18n.lyrics, lyrics, media, settings, floating, ui, apple
apple        -> (none)
```
<!-- architecture-policy:end -->

The app layer wires features through UI-facing interfaces. With JDK 17 and Python 3.10+, run `./scripts/check_architecture_boundaries.sh` to check source, JVM dependencies and policy. The `--source-only` option checks source. For a new package or dependency allowance, record the rationale in the policy and run `--update-docs` to regenerate both tables. Review reflection, native code and external library internals separately.

## State and storage

- `MainActivity` creates `MainGraph` to wire dependencies. `MainViewModel` owns UI state, `SavedStateHandle` preserves restorable operations, and `MainGraph` handles UI effects.
- `LyricsStorage` manages lyrics and indexes in app storage or a user-selected SAF directory. Writes are serialized; word timing and generated plain LRC are updated together, with rollback attempted on failure.
- Desired overlay visibility is separate from actual visibility. Pausing, locking the screen or visibility restrictions do not clear the user's intent to keep it enabled.
- Settings use `settings/store/`. UI text uses Android string resources; longer help and changelog content lives in `assets/`.

## Lyrics source limits and matching

### Spicy Lyrics

Spicy supports line-timed, word-by-word, and plain text lyrics and must be enabled manually. Lyrics and edits stay inside the app, expire 30 days after acquisition, and cannot be exported, shared as files or backed up. Source and contributor credits are preserved when displaying lyrics; requests are subject to rate limits. See the [Spicy API terms](https://developers.spicylyrics.org/terms).

Set `airlyrics.spicy.clientKey` in an untracked `local.properties` or user Gradle properties file, or use `AIRLYRICS_SPICY_CLIENT_KEY`. Use an `sl_pk_` key with client access enabled, never an `sl_sk_` secret key. Do not commit real keys. Without a configured key, Spicy is unavailable.

### Manual word-by-word search

NetEase Cloud Music, Kugou and QQ Music use a separate paginated catalogue. Preview stays read-only and applying uses the manual selection transaction. [Protocol, cancellation and failure isolation](../lyrics-core/MANUAL_WORD_LYRICS.md)

### Lyrics matching

Manual imports take priority over cached and online lyrics. Provider priority, scoring and timed and untimed fallbacks are defined in the [matching reference](lyrics-matching.md).
