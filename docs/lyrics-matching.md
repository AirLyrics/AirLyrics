# Shared lyrics matching

The matching policy for NetEase, LRCLIB, Musixmatch, and Spicy Lyrics lives in
`lyrics-core/src/matching.rs`. Define and test title variants, eligibility thresholds, and scoring
weights there so every provider uses the same rules.

## Shared path

1. `build_search_queries` starts with the original metadata and produces broader queries using
   variants of the title and artist. `build_search_keywords` makes free-text queries for NetEase
   and Spotify. It starts with the title, album, and artist when available, limits the plan to five
   rounds, and keeps the broadest query.
2. Providers convert API candidates to `MatchMetadata`. They keep the original metadata for
   display and native IDs for retrieval.
3. `score_candidate` applies a shared title threshold and the NetEase weights for title, artist,
   duration, and album. `is_confident_early_match` decides when a candidate can end the search.
   Related results with lower confidence stay eligible for the final fallback. Version and
   duration differences lower a candidate's score.
4. Providers remove duplicate native IDs and look for usable lyrics in ranked order. They handle
   lyric availability, instrumental responses, parse errors, authentication, and rate limits
   independently of the metadata score.

The policy handles Unicode compatibility, traditional and simplified Chinese metadata, multiple
artists, and translated title annotations. The first query uses the original title. A broader query
may omit a version suffix. Scoring uses the original metadata to account for version differences.
Default searches introduce no machine translation or unverified title alias.

A cross-script title with low text similarity is eligible only for the final fallback. It requires
a strong artist match, known durations within two seconds, and compatible versions. A localized
artist name adds confidence only when title and duration agree. These rules estimate whether the
metadata describes the same recording.

## Provider boundaries

| Provider | Query adaptation | Candidate handling / content |
| --- | --- | --- |
| NetEase | Shared free-text plan | Common scoring; early lyric attempts, then remaining ranked candidates |
| LRCLIB | Exact metadata request, then shared structured plan | Both exact and search results use common scoring; timed lyrics arrive with candidates |
| Musixmatch | Native matcher, then shared structured plan | Track results use common scoring; final subtitle matcher follows shared query variants, but exposes no candidate metadata to rescore |
| Spicy | Direct track ID when available; otherwise the shared free-text plan sent to Spotify | Exact-ID requests skip candidate search; search results use common scoring, merge rounds, preserve relevance on ties, and try at most four IDs |

Transport deadlines, cancellation, rate-limit cooldowns, endpoint parameter names and lyric decoding stay with their providers. Do not force these protocols into a single network loop. Source-specific tiebreakers may use native IDs or API relevance only after shared metadata scoring.

Spicy Lyrics accepts the track ID from the selected Spotify media session or from a track link or
ID entered manually. A direct lookup fetches that recording and verifies the response ID. If the
title is missing, AirLyrics requests it through Spotify oEmbed and keeps the lyrics if that request
fails. Results and previews show the title and ID. Word-timed previews keep their timestamps.

LRCLIB and Spicy Lyrics keep plain text as a fallback while looking for timed lyrics. You can
preview, save, and edit untimed results. The floating window requires timed lyrics.

## Validation

`cargo test --manifest-path lyrics-core/Cargo.toml` covers shared language/annotation cases and provider fallback behavior, including malformed content, request budgets and cancellation. Spicy adapter tests cover actual Spotify JSON metadata; LRCLIB exact-endpoint tests guard against bypassing the shared scorer.

Use a fixed song list to compare lyric availability. NetEase pure-music markers count as track
recognition. The historical lyric-coverage percentage counts timed lyrics and excludes those
markers. Keep earlier runs and manually review newly matched recordings for correctness.
The benchmark runner and its usage guide are maintained locally outside the tracked source tree.

## Explicit candidate search

The current-song lyrics card opens manual search. Its session keeps the query, sources, results,
preview, and cancellation state across rotation. The selected song remains the target when playback
changes.

The session starts with the sources and order from automatic search settings. Changes in the manual
source sheet apply to the current window on the next search. Each source has its own results page,
ranking, and scroll position.

Preview navigation follows the candidate even if the fetch fails. A successful empty lyric response
opens a blank preview the user can apply, with the usual replacement confirmation. Saving that
selection prevents automatic or word-track fallbacks from restoring old lyrics. The preview shows
provider text as returned.

A missing Musixmatch subtitle can also be selected as empty lyrics because the endpoint checks
subtitle availability for a known song. Other `NotFound` responses and network, access, or parse
failures are unavailable for selection.

The search fields describe the query. The original target song identifies where to save the
selection. When manual search starts, `LyricsSearchCoordinator` retires earlier requests. Only the request that owns the lookup can commit. On cancellation, the coordinator invalidates
queued automatic UI callbacks.

`ManualLyricsNative.requestJson` exposes the `search` and `fetch` operations in `manual.rs`. Search
ranks native metadata and IDs with the shared scorer and uses relaxed criteria. It deduplicates
candidates and returns up to 50 per source, subject to the provider's own limit.

Fetch uses the selected ID. Musixmatch skips the commontrack and matcher fallbacks, LRCLIB checks
the returned ID, and Spicy Lyrics checks the response's recording ID. AirLyrics persists lyrics only
when the user applies the selection. Spicy previews retain their access rules and expiry time.

Apple uses `AppleLyricsNative.requestManualJson` with credentials passed separately from the request.
Manual catalogue search requests up to 25 candidates without the automatic confidence or duration gates.
Each candidate carries its storefront; preview fetches that exact catalogue ID in that storefront and
checks the response ID. Missing lyrics remain unavailable. The existing Apple parser preserves word timing
and translations, and the normal manual selection transaction saves them together for later playback.
An Apple account is required for both search and preview; credentials are read again for each operation.

Manual word-by-word search has a separate paginated catalogue for NetEase Cloud Music, Kugou, and QQ Music.
It requests 20 recordings per page and fetches versions only for the selected recording. Matching ranks
the catalogue without automatically applying a result. See the [catalogue protocol](../lyrics-core/MANUAL_WORD_LYRICS.md)
for timing validation, partial failures, and per-source cancellation.

Applying obtains a manual commit lease, rechecks protected file revisions under the storage lock, and
uses `ManualLyricsSelectionStore` to save and publish a target-specific change. Imported, edited and legacy
local text require explicit replacement confirmation. Edited plain files now carry `manual_edit` provenance.
Independent word files survive replacement, but the selected version is loaded without attaching old word
tracks. Failed or canceled requests do not change the selection. Previously edited files without edit
provenance cannot be identified retroactively.

Spicy preview data stays in memory until the user applies the result. The selection store saves a
reference to the plain file or Spicy document. Playback uses that reference until deletion, expiry,
or replacement, subject to the Spicy Lyrics retention period.

Run `ManualSearchLiveInstrumentedTest` with the instrumentation argument `liveLyricsSearch=true` to
check candidate and preview availability by source. The test compares failed Musixmatch and Spicy
Lyrics requests with automatic lookup results. It stops at preview and reports live availability
separately from offline test results.
