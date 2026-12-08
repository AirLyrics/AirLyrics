# Contributing

[English](CONTRIBUTING.md) · [简体中文](CONTRIBUTING.zh-CN.md)

AirLyrics is actively maintained, with updates focused on stability and compatibility.

## Share feedback

Bug reports and suggestions are welcome on [GitHub Issues](https://github.com/AirLyrics/AirLyrics/issues).
If an issue already covers your case, you can add any new details there.

- When reporting a bug or compatibility issue, include your AirLyrics version, device model, Android
  version, steps to reproduce, and the expected and actual behavior. Add the music app, lyrics source,
  a screenshot, or a short recording when relevant.
- When suggesting an improvement, describe your use case and what you want to achieve.
- When reporting a translation or documentation problem, include the language, the screen or document,
  and the text that needs correction.

## Localization contributors

Thanks to everyone who has contributed to AirLyrics localization!

| Language | Contributor |
| --- | --- |
| Traditional Chinese (Taiwan, `zh-TW`) | [bingxyz](https://github.com/bingxyz) |
| Spanish (`es`) | [NokiaXP](https://github.com/NokiaXP) |

<a name="before-submitting-a-pr"></a>

## Maintenance checks

Before submitting a PR, review the entire diff yourself and verify that the changes work as intended.
This includes any AI-generated code. See Simon Willison's [Anti-patterns](https://simonwillison.net/guides/agentic-engineering-patterns/anti-patterns/).

Android lint uses the project script.

```bash
bash scripts/check_android_lint.sh
```

Use JDK 17 for the Gradle checks.

```bash
./gradlew :app:testDebugUnitTest -Pairlyrics.skipRustBuild=true
./scripts/check_localization.sh
./scripts/check_architecture_boundaries.sh
```

The debug APK build can skip rebuilding Rust.

```bash
./gradlew :app:assembleDebug -Pairlyrics.skipRustBuild=true
```

The Rust lyrics core has its own formatting, lint, and test checks.

```bash
cd lyrics-core
cargo fmt --check
cargo clippy --all-targets -- -D warnings
cargo test
```

For verification involving lyrics parsing, storage, imports, permissions, or SAF behavior, use the
`--fast` device suite. Use a test device whose AirLyrics installation and data can be replaced.
[Instrumentation test suites](instrumentation-tests.md)
