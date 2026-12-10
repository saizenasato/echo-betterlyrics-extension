# Better Lyrics extension for Echo Music Player

A [Echo](https://github.com/brahmkshatriya/echo) lyrics extension. It fetches lyrics from the
[Better Lyrics API](https://docs.betterlyrics.org/) and shows them in Echo's lyrics screen, in
sync with playback.

The extension is an `.eapk` file (an Android APK with Echo extension metadata). It does not
change the Echo app.

## What it does

- One lyrics candidate for the current track, loaded from Better Lyrics.
- Provider order: **TTML**, then **QQ Music (QRC)**, then **Kugou (LRC)**.
- For tracks that are not cached by the Better Lyrics API, the extension tries the
  community [Unison](https://unison.betterlyrics.org/) database, then
  [LRCLIB](https://lrclib.net/), then a direct Kugou lookup before giving up. Unison
  and LRCLIB need no API key.
- TTML is parsed with line timing and word timing. Word timing is kept with the lyrics.
- Echo follows playback, highlights the active line and seeks when you tap a line.
- Settings: provider choice and an optional API key.

### About syllable highlighting

Echo's current lyrics screen (`LyricsFragment`) follows playback only for `Lyrics.Timed`
lyrics. For those it scrolls to, and highlights, the line whose start time is the last one
before the playback position. `Lyrics.WordByWord` is shown one word per row and is not
followed by the screen.

So the extension returns **line timed** lyrics: every line has its real start and end time,
taken from the TTML paragraphs and syllables. This gives the highest synchronization that
Echo's native lyrics interface supports today. Per-syllable word timing is **not** shown by
the app, but it is parsed and kept in the lyrics extras
(`betterlyrics.syllables`), ready for a future app UI. The extension does not pretend that
Echo highlights words inside a line; it does not.

## Metadata sent to the API

For every track the extension sends what Echo knows:

| Parameter | Value |
| --- | --- |
| `s` | Track title, without featuring artists |
| `a` | Main artist |
| `al` | Album name |
| `d` | Duration in whole seconds |

Remix, live and similar version tags stay in the title, so an alternate version does not
silently match the studio lyrics. When the API returns a score below `0.20`, the result is
treated as an unreliable match and the next provider is tried.

## API behaviour and errors

| Status | Behaviour |
| --- | --- |
| `200` | Parse the body. Unparseable or empty bodies move to the next provider. |
| `404` | No lyrics for this provider. Move to the next provider. |
| `401` | Without a key, move to the next provider (cache miss). With a key, stop (invalid key). |
| `403` | Stop. Better Lyrics refused the request. |
| `429` | Stop. The `Retry-After` value is added to the message. |
| `5xx`, timeouts, DNS | Stop and show the error. |

The chain stops on `403` and `429` on purpose: the next provider would hit the same limit.
A `401` is retried on the next provider only when no API key is configured, because each
provider has its own cache and one may already hold the track. The extension never retries
in a loop and never tries to bypass authentication.

At the time of writing, Better Lyrics serves cached lyrics without a key. Uncached TTML,
QQ and Kugou lookups answer `401` without a key. Keys are not issued to new users at the
moment. Add a key in the extension settings if you have one; the extension sends it as the
`X-API-Key` header. No key is built into the code.

For a track that is not cached, the extension tries Unison, then LRCLIB, then Kugou
directly. If all three have nothing, play the track once with the original Better Lyrics
extension so the upstream fetch populates the cache, then retry here. You can also upload
lyrics at https://unison.betterlyrics.org.

## Build

Requirements: JDK 17 and the Android SDK with `compileSdk 36`.

```bash
./gradlew :ext:test          # unit tests
./gradlew :app:assembleDebug # APK
cp app/build/outputs/apk/debug/app-debug.apk better_lyrics.eapk
```

The APK carries the extension metadata (`id`, `name`, `class`, `version`, `icon_url`, ...)
and the `dev.brahmkshatriya.echo.lyrics` feature. GitHub Actions builds and uploads the
`.eapk` artifact on every push; it does not create releases.

## Install

1. Open Echo, go to **Settings → Extensions**.
2. Add the `.eapk` file (or install the APK).
3. Open the player, open the lyrics sheet and choose **Better Lyrics** from the extension
   menu.
4. Optional: open the extension settings to change the provider or add an API key.

## Project layout

```
ext/   Extension code: API client, TTML/QRC/LRC parsers, matching, mapping, tests
app/   Android wrapper that packages the extension as an APK
```

- `api/` – HTTP transport, endpoint calls, response models, typed errors
- `parse/` – TTML, QRC and LRC parsers (no extra XML dependency; `javax.xml` only)
- `match/` – metadata normalization and confidence check
- `res/` – provider order, fallback rules, small in-memory cache
- `echo/` – mapping to Echo's `Lyrics` model

## Tests

`./gradlew :ext:test` runs unit tests for:

- TTML parsing: lines, syllables, spacing, vocalists, background vocals, translations,
  empty lines, malformed XML, clock and unit time formats
- QRC parsing: word timing, tag form, malformed input
- LRC parsing: stamps, offset, repeated lines, last line end, empty input
- metadata matching: featuring artists, version tags, accents, free text search
- mapping: timed items, syllable extras, gap handling, playback line selection
- API client: parameters, encoding, API key header, 401/403/404/429/500, bad JSON
- fallback chain: TTML → QQ → Kugou, no fallback on auth/rate limits, cache
- key-free fallbacks: Unison, LRCLIB ranking and LRC parsing

Fixtures are local and synthetic, so tests do not depend on the network or on
copyrighted lyrics.

## Notes and limits

- Echo's lyrics screen shows one line at a time and does not paint words inside a line.
- A track with no lyrics shows Echo's normal empty or error state.
- The API does the final track match. The extension only normalizes metadata and checks the
  confidence score.

## License

MIT
