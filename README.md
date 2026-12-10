![Better Lyrics](assets/banner.png)

# Better Lyrics plugin for Echo

Synced lyrics for [Echo Music Player](https://github.com/brahmkshatriya/echo), powered by the
[Better Lyrics](https://betterlyrics.org) API.

## Features

- Synced lyrics with real line timing, so Echo follows the song and highlights the line that
  plays.
- Word and syllable timing from TTML is kept with the lyrics.
- Provider order: **Better Lyrics TTML → QQ Music (QRC) → Kugou (LRC)**.
- For tracks with no cached copy, the plugin also tries
  [Unison](https://unison.betterlyrics.org), [LRCLIB](https://lrclib.net) and a direct Kugou
  lookup. These need no API key.
- Optional API key in the extension settings. No key is built into the code.

## Install

1. Download the `.eapk` file from [Releases](../../releases).
2. In Echo, open **Settings → Extensions** and add the file.
3. Play a song, open the lyrics sheet, and pick **Better Lyrics**.

## Thanks to

- [Better Lyrics](https://betterlyrics.org) for the lyrics API, the synced TTML data and the
  [Unison](https://unison.betterlyrics.org) community database. This plugin would not exist
  without them.
- [LRCLIB](https://lrclib.net) for a free, key-free lyrics API.
- [Echo](https://github.com/brahmkshatriya/echo) for the extension system.

## Build

Needs JDK 17 and the Android SDK with `compileSdk 36`.

```bash
./gradlew :ext:test           # unit tests
./gradlew :app:assembleDebug  # APK
cp app/build/outputs/apk/debug/app-debug.apk better_lyrics.eapk
```

GitHub Actions tests every push and uploads the `.eapk`. A tag like `v1.0.0` builds the same
file and publishes it as a release.

## License

MIT
