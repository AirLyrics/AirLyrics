# Lyrics provider benchmark

Run the same song list before and after a change to compare lyric availability. A hit means a
provider returned usable timed lyrics. Check the recording and lyrics manually for a correct match.

## Setup

Use Python 3, JDK 17, Rust, and the Android build environment. Set `JAVA_HOME` to your JDK 17
installation or put Java 17 on `PATH`. The script checks the JDK and uses its compiler.

Gradle uses the project dependencies and writes their classpath to `app/build/lyrics-benchmark/`.
It honors `GRADLE_USER_HOME`.

Keep song lists, results, logs, and run manifests in the Git-ignored
`scripts/lyrics_benchmark/.local/` directory. The manifest stores the proxy setting for resuming a
run. Check song metadata, proxy addresses, and errors before sharing output.

Save your song list as `cases.json` in that directory. The script accepts a JSON array or
`{"cases": [...]}`. Only `title` is required. Enter `duration_sec` in seconds.

```json
[
  {"title": "Song title", "artist": "Artist", "album": "Album", "duration_sec": 240}
]
```

## Run

Run this command from the project root. Use a new output directory for each run.

```bash
python3 scripts/lyrics_benchmark/run.py \
  --input scripts/lyrics_benchmark/.local/cases.json \
  --output scripts/lyrics_benchmark/.local/results/baseline
```

- Defaults to NetEase, LRCLIB and Spicy. Select sources with `--providers netease lrclib spicy musixmatch`.
- Spicy needs a [configured publishable key](../../docs/ARCHITECTURE.md#spicy-lyrics). Use `--providers netease lrclib` to skip it.
- Add `--proxy <proxy-url>` if needed. Use an HTTP(S) URL without credentials.
- Add `--prepare-only --providers netease lrclib` to check the build and input without querying lyrics APIs.
- Add `--resume` to the original command to continue an interrupted run. Keep the input, providers, proxy and matching code unchanged.

Read `REPORT.zh-CN.md` for the summary and `comparison.csv` for per-song results. The runner records
errors separately and reports full-list coverage only after the run completes.

## Compare

After changing the matching code, run the same song list into another directory. Compare the two runs
with this command.

```bash
python3 scripts/lyrics_benchmark/compare.py \
  scripts/lyrics_benchmark/.local/results/baseline \
  scripts/lyrics_benchmark/.local/results/after \
  --input scripts/lyrics_benchmark/.local/cases.json \
  --output scripts/lyrics_benchmark/.local/results/delta
```

Read `DELTA.zh-CN.md` and `changes.csv`. Manually review newly matched songs.
