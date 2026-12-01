# Audiobookshelf for Light Phone

An [Audiobookshelf](https://www.audiobookshelf.org) client for the Light Phone III. Download books from your own server, listen offline, and keep your place in sync. Built with the [Light SDK](https://github.com/lightphone/light-sdk).

## Features

- Sign in with a username and password, or an API key (for single sign-on servers)
- Library with Continue and All Books, search by title, author, series or narrator, and a choice of library and sort order. Works offline
- Books download to the phone and play from there. Interrupted downloads resume
- Player: play/pause, skip 15 seconds, a seek bar (tap the times to switch between book and chapter), chapter list, speed (0.75x–2x), sleep timer (minutes or end of chapter), mark finished or not started
- Headphone skip buttons jump 15 seconds back or forward
- Plays in the background
- Progress syncs with the server, including listening done offline and progress from your other devices
- After a pause of more than 5 minutes, resumes 15 seconds back

## Screenshots

<img src="screenshots/1-library.png" width="240" alt="Library with books in progress" /> <img src="screenshots/2-search.png" width="240" alt="Search results for dungeon" /> <img src="screenshots/3-player.png" width="240" alt="Player" /> <img src="screenshots/4-chapters.png" width="240" alt="Chapter list" />

## Installing

Side-load only for now. Audiobookshelf isn't in Light's Tool Library yet.

Turn on USB debugging in Android's own settings (**Developer options → USB debugging**), not LightOS's. Then download the APK from [Releases](../../releases) and either drop it on [Light Phone Manager](https://github.com/greghare/light-phone-manager), or run:

```sh
adb install -r audiobookshelf-*.apk
```

To update, install the new APK the same way. No need to uninstall first. Uninstalling deletes your sign-in and downloaded books; your progress is safe on the server once it has synced.

## Using it

1. Enter your server address (e.g. `audiobooks.example.com` or `example.com/audiobookshelf`), then your username and password. For single sign-on, tap **Use an API key instead** and paste a key from Audiobookshelf → Settings → API Keys.
2. Tap a book, download it, and play. Keep the tool open while it downloads; the screen stays on until it's done.
3. To remove a download, use the menu (☰) on the player. Your progress is kept.

Requires Audiobookshelf 2.0+ (2.26+ for API keys), an audiobook library (no podcasts), and an account with download permission. Self-signed certificates don't work; use a public one (e.g. Let's Encrypt) or plain `http://` on your home network.

## Privacy

The tool only talks to your Audiobookshelf server. No analytics or ads. Your password is used to sign in and never stored; the server's tokens are encrypted with the Android Keystore. The Light keyboard can't hide input, so your password is visible as you type it.

## Known issues

- Volume buttons change the ringer volume, not media volume ([light-sdk #189](https://github.com/lightphone/light-sdk/issues/189)).
- No in-tool Bluetooth settings ([#191](https://github.com/lightphone/light-sdk/issues/191)). Pair headphones in LightOS settings.
- When Bluetooth headphones disconnect, playback continues on the speaker instead of pausing ([#300](https://github.com/lightphone/light-sdk/issues/300)).
- Offline listening doesn't count toward Audiobookshelf's listening stats.
- **Very long single m4b/m4a files may not play.** The phone's player runs out of memory past about 44 hours at 44.1 kHz (88 hours at 22 kHz). The tool warns you before downloading one. MP3s and multi-file books are fine at any length. To fix a long file, split it into parts in one folder on your server and rescan; Audiobookshelf treats the folder as one book. With ffmpeg: `ffmpeg -ss <start> -to <end> -i book.m4b -map 0:a -c copy "01 Part One.m4b"` (`ffprobe -show_chapters book.m4b` lists chapter times). Then remove and re-download the book on the phone.

## If playback gets stuck

Settings → **Reset Player** rebuilds the player. If that fails, the tool closes so it starts fresh next time.

This works around a Light SDK limit: a tool gets one audio player, and if it isn't released properly every later tap does nothing until the phone restarts. This tool manages that player carefully and shows an error rather than failing silently.

## Development

The tool lives in [`tool/`](tool). Everything else is the upstream Light SDK; the few changes to it are in commits prefixed `SDK:`. Needs JDK 17 and 21 and the Android SDK (API 36).

```sh
./gradlew :tool:assembleDebug -DlightSdk.toolOnly=true      # build
./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true  # tests
adb install -r tool/build/outputs/apk/debug/tool-debug.apk   # install
```

For the LightOS emulator, switch `serverPackage` in `tool/lighttool.toml` and build with `-DlightSdk.allowAltServerPackage=true`. Player logs: `adb logcat -s AbsPlayback`.

## Credits

Player design adapted from [fenleon/audiobooks](https://github.com/fenleon/audiobooks) (MIT). API usage follows the official [audiobookshelf-app](https://github.com/advplyr/audiobookshelf-app).

Unofficial; not affiliated with Audiobookshelf or The Light Phone, Inc. See the [original light-sdk README](https://github.com/lightphone/light-sdk#readme).
