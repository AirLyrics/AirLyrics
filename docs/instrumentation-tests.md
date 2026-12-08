# Android instrumentation suites

PR and push checks run without an emulator. The [instrumentation workflow](../.github/workflows/android-instrumentation.yml)
runs `--full` weekly and by default on manual dispatch. Manual runs can select a suite.

| Suite | Selection |
| --- | --- |
| `--fast` | Core UI navigation, search, storage, JNI, and layout tests |
| `--stress` | Repeated real rotation and changes to resolution, density, font, RTL, and IME |
| `--hardware` | SpicyLyrics committed hardware frame comparisons |
| `--full` | All offline tests above |

On a connected emulator or disposable test device, run:

```bash
bash scripts/run_instrumentation_ci.sh --fast
bash scripts/run_instrumentation_ci.sh --full
```

The separate `--live` suite requires network access. Run with JDK 17. The
script builds the debug and test APKs in one Gradle invocation and builds the Rust JNI
library if it is missing. It writes device state and
logcat to `app/build/test-diagnostics/`. Per-test failure state and screenshots are
included in the connected Android test additional output. Running connected tests may
replace an installed AirLyrics app and its data on the selected device.
