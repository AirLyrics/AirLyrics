# Lyrics Format

[English](LYRICS_FORMAT.md) · [简体中文](LYRICS_FORMAT.zh-CN.md)

AirLyrics supports local imports of `.lrc`, `.ttml`, and `.txt` files.

## Plain Text (TXT)

Save untimed lyrics in a UTF-8 `.txt` file. AirLyrics keeps the text and blank lines so you can
save and edit them in the app. The floating window requires timed lyrics.

## Plain LRC

For the simplest LRC form, use one timestamp per line.

```lrc
[00:12.34]This is a lyric line
[00:15.60]This is the next lyric line
```

The timestamp format is `[mm:ss.xx]`, where `mm`, `ss`, and `xx` represent minutes, seconds, and
centiseconds.

## Translated Lyrics

Put the original and translation on one line with ` / ` between them.

```lrc
[00:12.34]大好きだって 大切だって / I love you, I love you
```

You can also put them on separate lines with the same timestamp.

```lrc
[00:12.34]大好きだって 大切だって
[00:12.34]I love you, I love you
```

When several lines have the same timestamp, AirLyrics uses the first as the original and the later
distinct lines as translations. It saves them together on one line.

## Word-by-word LRC

In enhanced LRC, add a line timestamp and a timestamp for each word of the original lyric.

```lrc
[00:12.34]<00:12.34>I <00:12.60>love <00:12.95>you
```

Put the translation on a separate line with the original lyric's line timestamp.

```lrc
[00:12.34]<00:12.34>大<00:12.60>好き<00:12.95>だって
[00:12.34]I love you, I love you
```

AirLyrics stores one editable lyric type per song. To switch types from the current song's import
screen, remove the existing lyrics first. To switch types directly, use **Import and replace** in
**Saved lyrics**.

After you import word-by-word lyrics, AirLyrics generates a plain LRC and keeps it in sync. To
change or remove these lyrics, edit or delete the word-by-word version.

Use the word-by-word option to import LDDC's verbatim LRC or enhanced LRC. Batch import detects both
forms automatically.

```lrc
[00:01.000]你[00:01.500]好[00:02.000]
[00:01.000]<00:01.000>你<00:01.500>好<00:02.000>
```

Both examples encode the same lyric line. Keep the final end timestamp in square-tag verbatim LRC.
AirLyrics preserves pauses and millisecond timing.

When lines share a start time, put the original first, then translations and romanization. AirLyrics
merges translations and romanization into the plain lyrics.

## TTML

AirLyrics imports the TTML fields listed in this guide, including some timing and translation
fields used by Apple Music and AMLL.

Line-timed TTML puts timing on each `<p>`:

```xml
<tt xmlns="http://www.w3.org/ns/ttml">
  <body>
    <div>
      <p begin="00:12.340" end="00:15.600">This is a lyric line</p>
      <p begin="00:15.600" dur="2.400s">This is the next line</p>
    </div>
  </body>
</tt>
```

Word-timed TTML also puts timing on lyric `<span>` elements:

```xml
<tt xmlns="http://www.w3.org/ns/ttml">
  <body>
    <div>
      <p begin="00:12.340" end="00:15.600"><span begin="00:12.340" end="00:12.600">I </span><span begin="00:12.600" end="00:13.100">love </span><span begin="00:13.100" end="00:15.600">you</span></p>
    </div>
  </body>
</tt>
```

TTML timing accepts clock times such as `00:12.340` and `00:00:12.340`, or offset times such as
`12.34s`. Use `end` for the end time or `dur` for the duration.

Supported translations include inline elements with the `x-translation` role and Apple Music head
translations linked to lyric lines by `itunes:key`.

- Use **Lyrics** to import line-timed or word-timed TTML as line-timed lyrics.
- Use **Word-by-word lyrics** when every valid lyric line has timed `<span>` elements. For
  line-timed or mixed-timing TTML, use **Lyrics**.

AirLyrics stores editable lyrics separately from the source TTML. It omits styling and complex
multi-voice presentation data.

## Compatible LRC Variants

These common variants are also supported:

```lrc
[00:12.34]Lyric
[00:12:34]Lyric
[01:02.345]Lyric
[00:12.34][00:15.60]Repeated lyric
```

AirLyrics also tries to read compact LRC exported by some tools.

```lrc
[00:00:58]Line A[00:01:20]Line B[00:02:18]Line C
```

For hand edits, first expand compact lyrics to one timestamp per line.

## Complete Support Reference

### Files and Import Options

| File contents | Lyrics option | Word-by-word lyrics option |
| --- | --- | --- |
| Plain text (TXT) | Supported; no floating display | Not supported |
| Plain LRC, including translations | Supported | Not sufficient on its own; plain lines at matching timestamps can translate word-timed lines |
| Word-timed LRC with line and word tags | Word tags are not interpreted; use the word-by-word option | Supported |
| Line-timed TTML | Supported | Not supported |
| Word-timed TTML | Supported, flattened to lines | Supported |
| Mixed line- and word-timed TTML | Supported | Not supported; every valid lyric line needs word timing |
| AirLyrics word-timing JSON | Not supported | Compatible; see the structure below |

Use `.txt` for untimed text, `.lrc` for LRC, and `.ttml` for TTML. When the filename and type are inconclusive, the app tries to detect the contents. It does not convert unrelated formats automatically.

### LRC Timestamps and Variants

The same time forms work inside word tags `<…>`:

| Timestamp example | Meaning |
| --- | --- |
| `[00:12]` | 12 seconds, no fraction |
| `[00:12.3]`, `[00:12:3]` | 12.3 seconds, one fractional digit |
| `[00:12.34]`, `[00:12:34]` | 12.34 seconds, two fractional digits |
| `[00:12.345]`, `[00:12:345]` | 12.345 seconds, three fractional digits |
| `[1:02.34]` | Minutes may also use one digit |

Use one or two digits for minutes and two digits for seconds, with seconds below 60. Use up to
three fractional digits. The third field gives a fraction of a second, so `[00:00:58]` means
**0.58 seconds**. Use minutes and seconds for LRC timestamps.

Plain LRC also supports these forms:

| Form | Example and handling |
| --- | --- |
| Multiple timestamps | `[00:12.34][00:15.60]Repeated lyric`: shown at both times |
| Compact lines | `[00:12.34]First line[00:15.60]Second line`: split at the timestamps |
| Translation on separate lines | At the same timestamp, the first line is the original and later distinct text becomes translation |
| Inline translation | `[00:12.34]Original / Translation`: ASCII `/` requires whitespace on both sides |
| Full-width separator | `[00:12.34]Original／Translation`: spaces around `／` are optional |
| Multiple translations | `[00:12.34]Original / Translation one / Translation two` |
| Translation only | `[00:12.34]/ Translation`: whitespace is required after `/` |
| Empty lyric line | `[00:12.34]`: preserved as an empty timed line in plain lyrics |
| Metadata | Separate tags such as `[ar:Artist]`, `[ti:Title]`, `[al:Album]` and `[by:Creator]` are retained |

AirLyrics retains `[offset:…]` as metadata. Use **Lyrics offset** in the app to shift timing. A
credit line such as `Lyrics: A / B` stays together. Include at least one timed line with lyric text, and give every nonempty lyric line a timestamp.

Additional word-timed LRC rules:

- Enhanced LRC needs a line tag `[…]` and word tags `<…>`; verbatim LRC uses square tags throughout and ends with a timestamp. Word times must not precede the line start or run backwards.
- Put each original line on its own row; do not duplicate a word-timed passage with multiple line tags. Put translations on separate plain LRC rows with the same line timestamp.
- Keep spaces between words in the text, for example `<00:12.34>I <00:12.60>love <00:12.95>you`.
- An empty trailing tag sets the preceding word’s end time. Consecutive end/start tags preserve pauses. Without an end tag, the next line start or a 400 ms fallback is used.

### TTML Timing and Structure

| Time form | Examples |
| --- | --- |
| Hours, minutes, seconds | `01:02:03`, `01:02:03.004` |
| Minutes, seconds | `02:03`, `02:03.45` |
| Seconds only | `95`, `95.5` |
| Seconds with `s` | `12s`, `12.34s`, `12.3456s` |

The first three forms allow up to three fractional digits. Values ending in `s` may have more digits and are rounded to milliseconds. Clock minutes and seconds must be below 60. Units `ms`, `m`, `h`, frames (`f`), ticks (`t`) and frame-based clocks are not supported.

- Use a `<tt>` root with one `<body>`. Every lyric `<p>` needs `begin` and either `end` or `dur`. When both are present, `end` takes precedence. If `<body dur="…">` is set, lines must end within that duration.
- Timed word `<span>` elements also need `begin` and `end` or `dur`, within their parent line's range. Nonempty segments must end after they start.
- Times are measured from the start of the song; parent `begin` values are not added. Timing on a `<div>` alone is not inherited by its `<p>` elements.
- Namespace prefixes are supported. `itunes:timing="Line"` ignores word timing; `Word` or an omitted declaration allows timed `<span>` elements.
- `<br/>` becomes a space. Formatting elements retain their text, not their styling.

### TTML Translation Forms

Place **inline translations** inside the lyric line using `ttm:role="x-translation"`:

```xml
<tt xmlns="http://www.w3.org/ns/ttml"
    xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
  <body>
    <p begin="12s" end="15s">Hello<span ttm:role="x-translation">你好</span></p>
  </body>
</tt>
```

**Apple Music head translations** link `text for` to the lyric line's `itunes:key`:

```xml
<tt xmlns="http://www.w3.org/ns/ttml"
    xmlns:itunes="http://itunes.apple.com/lyric-ttml-extensions">
  <head>
    <metadata>
      <iTunesMetadata xmlns="http://music.apple.com/lyric-ttml-internal">
        <translations>
          <translation type="subtitle" xml:lang="zh-Hans">
            <text for="L1">你好</text>
          </translation>
        </translations>
      </iTunesMetadata>
    </metadata>
  </head>
  <body>
    <p begin="12s" end="15s" itunes:key="L1">Hello</p>
  </body>
</tt>
```

Inline and head translations can be combined, with duplicate text removed. Background vocals (`x-bg`), romanization (`x-roman`) and ruby readings are ignored, leaving the main lyrics; separate vocal tracks are not provided. DTDs, external entities, nested `<p>` elements and nested timed `<span>` elements are not supported.

### AirLyrics Word-Timing JSON (Compatibility Format)

Use **Word-by-word lyrics** to import JSON in this compatibility format. For new files, use LRC or TTML.

```json
[
  {
    "startMs": 12000,
    "endMs": 15000,
    "text": "Hello world",
    "tokens": [
      {"text": "Hello ", "startMs": 12000, "endMs": 13000},
      {"text": "world", "startMs": 13000, "endMs": 15000}
    ]
  }
]
```

Use milliseconds for timing. Each line needs nonempty `text`, valid start and end times, and at least
one valid segment in `tokens`. A line may include a `background` boolean.

You can also wrap the array in `{"metadata": ["[ar:Artist]"], "lines": [...]}`. Put the line array in
`lines` and omit `metadata` if you have none. JSON from another tool must use this structure.

### Formats Requiring Conversion

Convert SRT, ASS, QRC, KRC, YRC, and other unsupported files, including encrypted or compressed
lyrics, to one of the formats above. Convert the contents and use the corresponding extension. For
TTML, use the timing and structure described in this guide.
