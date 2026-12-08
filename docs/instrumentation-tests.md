# Android instrumentation suites

PR and push checks run without an emulator. The instrumentation workflow runs `--full` weekly.
When you run the workflow manually, choose a suite or keep the default, `--full`.
[Instrumentation workflow](../.github/workflows/android-instrumentation.yml)

| Suite | Selection |
| --- | --- |
| `--fast` | Core UI navigation, search, storage, JNI, and layout tests |
| `--stress` | Repeated real rotation and changes to resolution, density, font, RTL, and IME |
| `--hardware` | SpicyLyrics committed hardware frame comparisons |
| `--full` | All offline tests above |

Use JDK 17 and connect an emulator or a test device whose AirLyrics installation and app data can
be replaced. Run the command for the suite you want to check.

```bash
bash scripts/run_instrumentation_ci.sh --fast
bash scripts/run_instrumentation_ci.sh --full
```

The separate `--live` suite requires network access.

The script builds the debug and test APKs in one Gradle invocation and builds the Rust JNI library if it is
missing. It saves device state and logcat to `app/build/test-diagnostics/`. For failed tests, find
the state and screenshots in the connected Android test additional output.
