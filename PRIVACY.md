# Privacy Policy

[English](PRIVACY.md) · [简体中文](PRIVACY.zh-CN.md)

AirLyrics shows synced lyrics in a floating window on Android. The developer receives no personal
data from the app. Online features connect directly to the services they use.

## Data collection

AirLyrics has no server that collects personal data.

AirLyrics does not use analytics, advertising SDKs, tracking SDKs, its own account system, or crash-reporting services. Apple Music sign-in is optional.

## Permissions

AirLyrics asks for each of these Android permissions only when a feature needs it.

| Permission / access     | Purpose                                                                              |
|-------------------------|--------------------------------------------------------------------------------------|
| Display over other apps | Shows the floating lyrics window above other apps                                    |
| Notification access     | Detects current media playback information from local notifications / media sessions |
| Notifications           | Keeps the foreground floating lyrics service visible to Android                      |
| Usage access            | Checks whether apps selected in Display scope are visible (Android 10+)               |
| Nearby devices          | Lists paired devices and checks the Bluetooth audio output for optional Bluetooth lyrics |
| Internet access         | Searches for lyrics, signs in to Apple Music, and checks for app updates where available |
| File picker             | Lets the user import or export local lyrics files                                    |
| Install unknown apps    | Lets supported builds request installation of an update through Android              |

Notification access is used locally on the device to detect media playback metadata such as the playing app, title, artist, album, playback state, and available media controls. AirLyrics does not upload notification content.

Usage access is optional and used locally only for Display scope. AirLyrics does not read app content or upload usage data.

Bluetooth lyrics is off by default. If enabled, AirLyrics saves the addresses of the devices you
select in private app storage. It does not scan for nearby devices or upload Bluetooth identifiers.
While the selected Bluetooth output is active, the current line and track information are published
as Android media metadata. Other media controls, including a lock screen, watch, or app with
notification access, may also read this information. Device selection controls when publishing starts
and stops. Android can share the metadata with more than one display.

## Local data

AirLyrics may store app settings, selected media source information, apps selected for Display scope,
local lyrics records, cached lyrics, and recent lyric download records on your device.

If you sign in to Apple Music, AirLyrics encrypts the account token and storefront and saves them in
private app storage. It migrates an existing session once it can encrypt it. Apple's sign-in page
may store cookies in Android WebView.

Online lyrics requests send the data described below directly to lyrics providers and music catalogs.
Other local data stays on the device unless you export, share, back up, or otherwise transfer it.

## Online lyrics search

When the user searches lyrics online, AirLyrics sends the search request required by the lyrics provider. This may include song-related metadata such as title, artist, album, and duration.

To match alternate titles, automatic lookups through NetEase Cloud Music, Musixmatch, or LRCLIB may also query the iTunes catalog and QQ Music. Some manual searches also use the iTunes catalog to match titles. The iTunes requests may include the song title, artist, or catalog identifiers. QQ Music requests may include the song title or track ID. These services also receive the requesting IP address.

When you select Unison, AirLyrics sends the search terms or the song title and artist directly to
Unison. Automatic lookups may include the album and duration. Previews use the selected lyric version ID.

The **Try word-synced search** option connects directly to NetEase Cloud Music, Kugou, or QQ Music. Requests may include your query, the selected song ID or hash, and the provider's lyric ID and access key.

Except for Apple Music account requests, AirLyrics does not add account tokens, analytics identifiers, or advertising identifiers to lyrics searches.

Apple Music sign-in takes place on Apple's page inside the app. AirLyrics does not read your Apple ID
password. It sends the saved account token directly to Apple to validate your account and request lyrics.

When you sign out of AirLyrics, it removes the saved token and storefront. Apple's WebView cookies
may remain on the device. AirLyrics excludes the saved session from Android backup and device transfer.
Sign in again on the new device to use Apple Music lyrics.

When Spicy Lyrics is selected, AirLyrics uses a Spotify track ID supplied by the selected Spotify player or entered by you to request lyrics directly from the Spicy Lyrics API. Without an ID, it sends the song title to Spotify to identify the recording first. For pasted IDs, it also asks Spotify for the track title. Spicy requests use the app's publishable API key. These services receive normal network information such as the requesting IP address. No AirLyrics server is involved.

AirLyrics keeps Spicy lyrics and their edits in private app storage for up to 30 days after acquisition.
It excludes this content from backup, file export, and sharing. After expiry, AirLyrics blocks access.
It removes expired content when you try to open it, when the app starts, or during scheduled cleanup.
Android may delay scheduled cleanup while the app is stopped.

## App updates

Builds with in-app updates enabled automatically check GitHub for new releases. GitHub receives normal network information such as the requesting IP address. Tapping **Update** downloads the APK to the app cache. Android asks for confirmation before installing it.

## Third-party services

Online lyrics providers receive the requests needed to return lyrics. Apple also receives account requests when you sign in to Apple Music. Each service controls its own privacy practices.

## Children

AirLyrics is not designed to collect personal data from anyone, including children.

## Changes

This privacy policy may be updated when AirLyrics changes how permissions, local storage, or online lyrics search work.

## Contact

Post questions or report issues on [GitHub Issues](https://github.com/AirLyrics/AirLyrics/issues).
