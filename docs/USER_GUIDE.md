# User Guide

[English](USER_GUIDE.md) · [简体中文](USER_GUIDE.zh-CN.md)

## Table of contents

1. [First launch](#first-launch)
2. [Select a player](#select-a-player)
3. [Use floating lyrics](#use-floating-lyrics)
4. [Lyrics and local files](#lyrics-and-local-files)
5. [App updates](#app-updates)
6. [Troubleshooting](#troubleshooting)

## First launch

1. In **Settings > System**, enable **Notification access** and **Overlay**.
2. Play music. Open **Media** and select the player you want AirLyrics to follow.
3. Open **Floating** and tap **Show** in the bottom bar.

## Select a player

AirLyrics remembers your selection in **Media**. Actions for the current song use the track playing
in that player.

AirLyrics tries to select a player automatically at startup. After granting **Notification access**,
select the player in **Media**, even if it already appears in the list. If the list is empty, start
playback in your music app and check **Notification access**.

## Use floating lyrics

- When **Click-through** is on, tap **Adjustment mode** in the AirLyrics notification to drag or
  interact with the window.
- Turn on **Auto-hide > When playback is paused** to hide the window on pause. The window reappears
  when you resume playback. There may be a short delay.
- On Android 10 or later, open **Display scope** to show lyrics only over selected apps. If prompted,
  tap **Grant usage access**. Tap **Choose apps**, select the apps, and tap **Enable**. Apps in split
  screen, freeform windows, and picture-in-picture count as visible.
- Use **Lyrics offset** to adjust timing for the current song. AirLyrics saves the offset separately
  from the source file.
- Set **Window layout > Rotation angle** to tilt the window. Drag a slider to preview the change
  or tap its value to enter a number.
- Tap **Preset > New** to save the current style. Touch and hold a custom preset to delete it.
- In **Content**, choose one of the two **Both** layouts to put the translation above or below the original.
- In **Word-by-word lyrics**, choose a style or turn on **Hide unsung words**.
- Under **Interlude animation**, set **Lyrics gap** to show dots between lines that are far enough apart.
- In **Highlight effects**, adjust the highlight color and the strength and spread of the glow.
- In **Font**, import, preview, and manage custom fonts, including TTC collections.
- On supported devices, use **Blur amount** to adjust the window's background blur.

### Bluetooth lyrics for Apple Music

1. Play a song in the official Apple Music app. Select **Apple Music** in **Media** and enable floating lyrics.
2. Open **Settings > System > Bluetooth lyrics**. On Android 12 or later, allow access to paired devices.
3. Select the Bluetooth audio devices you want to use. Connect one at a time. If no device is selected,
   AirLyrics leaves the original song information alone.

The Bluetooth title follows the current line from the selected AirLyrics source. It stays empty before
the first timestamp and for songs without synced lyrics. The artist field shows the song and artist
separated by a middle dot. Pausing holds the current line. Turn off Bluetooth lyrics or floating lyrics
to stop publishing. The setting is off by default.

This feature uses a local media session and a silent audio track without requesting audio focus.
Android decides which session appears on each display. Some receivers cache titles or substitute
text for empty titles. Use a single Bluetooth A2DP output. Separate app audio routing and simultaneous
outputs can prevent correct detection.

## Lyrics and local files

Manage lyrics in **Settings > Lyrics**. AirLyrics checks imported lyrics first, then the local
cache. If automatic search is on, it checks online sources next.

### Import and store lyrics

In **Settings > Lyrics > Current song lyrics**, tap **Import lyrics for current song**. Choose the
lyric type, then select the file.

Import LRC or TTML files for timed lyrics, including word-by-word lyrics. You can import TXT files
to save, read, and edit plain text lyrics in the app. The floating window requires timed lyrics.
For examples, see [Lyrics Format](LYRICS_FORMAT.md).

Uninstalling AirLyrics deletes its default lyrics folder. To change folders, tap
**Local lyrics folder > Choose lyrics save folder**. If you already have saved lyrics, choose an
empty folder. AirLyrics copies the lyrics and keeps your song matches. The originals stay in the
previous folder.

### Edit saved lyrics

Open a saved lyric. Use **Edit all** to edit the full text of a synced lyric, or **Timeline** to
edit it line by line. Word-by-word lyrics support line and word timing, translations, and background
vocals.

In **Full line**, put a `<mm:ss.SSS>` timestamp before each word and an end timestamp after the
last word. Tap **Update words**, then save.

### Manage saved lyrics in batches

In **Settings > Lyrics**, open **Recent local lyrics > View all**. In **Saved lyrics**, touch and
hold a song, then drag across other songs to select them. You can also tap **Select multiple**.

- Tap **Export** to save a ZIP with LRC files for timed lyrics and TXT files for plain text lyrics.
  Export skips Spicy Lyrics entries and files AirLyrics cannot read.
- Extract the files before editing them, and keep the `airlyrics-key` tags in the LRC files. Tap
  **Import and replace**, review the matches, and confirm to replace the saved lyrics and their types.
- Tap **Delete** to remove the selected lyrics, including line-timed, word-by-word, and plain text
  lyrics.

AirLyrics matches each imported file to a selected song.

1. A file with an `airlyrics-key` tag matches by that tag.
2. If you select one song and import one file without an `airlyrics-key` tag, the file matches that song.
3. For other files, AirLyrics uses the LRC title and artist tags. If a file has no title tag, use a
   filename such as `Title - Artist.lrc` or `Title - Artist.txt`.

AirLyrics skips unmatched and ambiguous files. If multiple files match the same song, it skips
those files too.

### Online lyrics sources

In **Settings > Lyrics**, choose which sources AirLyrics searches automatically and in what order.
AirLyrics prefers synced lyrics. For some sources, it broadens the search if the first match has
no timing. LRCLIB and Spicy Lyrics may return plain text. If the result is for the wrong version of the
song, check the artist and track length, then try adjusting your search.

To use Apple Music lyrics, sign in under **Settings > Lyrics > Apple Music account**. AirLyrics
opens Apple's sign-in page in the app. Word timing and translations depend on the song and the
account's storefront. You can sign out from the same settings page.

### Manual lyrics search

1. In **Settings > Lyrics > Current song lyrics**, tap **Search lyrics**.
2. Edit the title or artist. To edit the album, open **More conditions**. Use the reset icon beside
   an edited field to restore its original value.
3. Choose the sources and search. Swipe between sources and open a result to preview it. Use the
   copy buttons to copy the lyrics or translation.
4. Tap **Apply lyrics** to use the result for the song shown at the top of the screen.

On the NetEase source page, tap **Try word-synced search** to search NetEase Cloud Music, Kugou,
and QQ Music. Choose a recording, then a lyric version to preview and apply. Album and duration are
optional. Enter the duration as `min:sec`. Tap **Try to fetch more results** to load more recordings.

Unison, LRCLIB, Musixmatch, Spicy Lyrics, and Apple Music can return word-by-word lyrics when
available. On the Spicy source page, tap **Search by Spotify ID** and paste a Spotify track link
or a 22-character track ID. AirLyrics can use the current track ID when Spotify provides it.

## App updates

Release builds check GitHub for updates by default.

1. In **Settings > About**, tap the version number.
2. If **Update available** appears, open it and tap **Update**.
3. After the download finishes, tap **Install** and confirm in Android.

## Troubleshooting

### The floating window does not appear

Select a player in **Media** and check **Overlay** in **Settings > System**. Then open **Floating**
and tap **Show** in the bottom bar.

### The notification says "Display blocked"

AirLyrics shows this status when floating lyrics are enabled and the window is hidden.

- If **Display scope** is on, open an app you selected. To remove the app restriction, open
  **Display scope** and tap **Disable**.
- If **Auto-hide > When playback is paused** is on, resume playback.
- Turn on the screen and unlock your device.
- Check **Overlay** in **Settings > System**. If you use **Display scope**, check **Usage access** too.

If **Display scope** still behaves inconsistently, set AirLyrics battery usage to **Unrestricted**
in Android settings.

For other known issues, search [GitHub Issues](https://github.com/AirLyrics/AirLyrics/issues).

Thanks for reading this guide.
