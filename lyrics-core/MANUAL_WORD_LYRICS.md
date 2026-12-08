# Manual lyric catalogue and version selection

Manual word-by-word search supports NetEase Cloud Music, Kugou, and QQ Music. It uses the existing
Rust/JNI cancellation path, HTTP clients, lyric models, and transactional selection store.

## Query and target

The search can describe a different recording from the song that receives the selected lyrics.
The dialog starts with the title and artist from the current search or the previous word query.
Album and duration start empty. Use **Album and duration (optional)** to supply those fields. Enter duration as `min:sec`. The
info icon explains how duration affects ranking. The dialog restores draft fields, expanded
sections, and inline help after recreation.

Switching the target cancels catalogue, detail, and download requests. The dialog accepts results
only for the current target. Applying the choice writes the lyrics and publishes the lyric-change
event.

## Read operations

- `word_catalog` searches by title and artist and requests 20 recordings per page. It returns
  only catalogue metadata, including stable provider IDs or hashes, relevance groups, and confirmation
  hints. Recordings are ranked by metadata. The catalogue keeps all fetched recordings available,
  with less-related results in an expandable list. If the first query finds no related title, the
  shared planner can supply up to two alternate queries. Later pages use the last successful
  keyword returned with the page and `has_more`.
- `word_options`: exact selected recording. NetEase requests lyrics using its song
  ID and returns independently selectable line and verified YRC versions from the
  same response. Kugou queries lyrics using the selected hash and lists every
  returned valid candidate, preserving lyric ID, access key, creator, rating,
  explicit title/artist/duration and confirmation hints. It downloads none.
  QQ requests lyrics for the selected numeric song ID and returns a verified QRC
  version, or a line version if the response only contains line timing.
- `word_download`: one selected Kugou lyric ID/access key. KRC is decoded and
  verified before being labelled word-synced. A timed line-only KRC is a separate
  line choice; plain text is reported as lacking a synced version.

The NetEase catalogue uses the ncmapi client with explicit limit and offset parameters. A manual
EAPI lyric request uses `-1` to request lyric versions. AirLyrics keeps valid LRC if YRC or its
translation fails to parse. LRC uses `tlyric` for translation and YRC uses `ytlrc`, each from the
same response.

The Kugou catalogue uses the signed v2 search endpoint with an HTTPS legacy fallback. Requests and
pagination use 20 recordings per page. A rate limit ends the catalogue request for that source.

QQ uses `musicu.fcg` with anonymous mobile parameters. Optional session setup has a three-second
limit, and successful identities are cached for one hour. Mobile search has one Lite compatibility
fallback. It requests 20 songs per page with explicit page numbers, and returns a source error
immediately on a rate limit.

QQ uses the same numeric song ID for selection, fetching, and response validation. The displayed
title includes the subtitle and version. After selection, `GetPlayLyricInfo` requests QRC and its
translation for that ID. Catalogue search only fetches metadata.

QRC cloud payloads use modified DES tables and zlib. Input and decompressed size
are capped at 2 MiB. XML extraction preserves LyricContent newlines and unescapes
entities without allowing DTDs. QRC word tags follow their text and contain
absolute start/duration values. Validated segments retain punctuation and line
end times; provider type flags alone never grant a word label. Plain LRC remains
a line option, empty/plain text is absence of synced lyrics, and malformed
ciphertext/timing is a failure. Invalid translation leaves valid original lyrics
available with a partial error.

Protocol references: [LDDC v0.9.2 qm.py](https://github.com/chenmozhijin/LDDC/blob/v0.9.2/LDDC/core/api/lyrics/qm.py)
and [Lyrics-Helper 39e5883](https://github.com/ChouChiu/Lyrics-Helper/tree/39e58839bd52a881b6011be8f8d19c34380adf8e).
Only the Apache-2.0 Lyrics-Helper crypto implementation is adapted; its license,
original attribution and modification notice ship in
`app/src/main/assets/third_party/lyrics-helper/`.

## UI and failure isolation

Select a recording in the catalogue to see its lyric versions. Select a version to preview it,
then apply the one you want. The info icon on an uncertain recording opens a hint in that row.

At the end of the catalogue, **Try to fetch more results** requests another page. The footer also
shows source failures and other results. Use the toolbar to edit the query or return to the
previous search step.

Each source tracks loading, empty results, errors, and pagination independently. A failed page or
source leaves successful rows available. You can retry a failed Kugou download while keeping the
other versions visible. The JNI response keeps valid versions when another version is malformed.
NetEase keeps its line lyrics if YRC is malformed. QQ keeps the original lyrics if translation
fails to parse.

Direct HTTP requests time out after 10 seconds. A JNI operation has a 25-second budget. Requests
limit response and decompression sizes, and cancellation tokens discard stale callbacks. Catalogue
sources may run in parallel, with one selected lyric download at a time. The session caches details
for up to 16 recordings. Changing the query or song target clears the cache. Cancellation resets
loading state before reuse.

Stable keys include provider, recording/lyric identity and timing kind. Different
providers or lyric IDs remain independent, even if displayed titles are equal.
Persistence keeps the actual provider and the existing word timeline format.

## Verification

Offline Rust fixtures cover YRC absolute/KRC relative word times, malformed timing,
zero-duration punctuation, line rounding, KRC decompression and translation, and
independent line/YRC results with partial failure. QQ fixtures also cover numeric
song-ID parameters, pagination/subtitles, fixed cloud ciphertext, XML entities and
newlines, postfix QRC timing, line-only/plain/empty responses, translation failure,
zero-duration credit lines, and bounded decompression.
Kotlin tests cover lazy catalogue IO, pagination, low relevance expansion,
source/page failure, exact recording requests, selected
Kugou candidates beyond the old cap, cancellation, cache reuse, explicit query
conditions, recreation, three-source error isolation, QQ source labels, target
changes after QQ preview, and persisted provider/word timeline recovery for all
three providers.

Use device testing with real songs to check provider availability and measure live match rates. The
offline fixtures check the matching and storage behavior against fixed inputs.
