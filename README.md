# Tellybox — IPTV player for Fire TV

A personal IPTV player for Amazon Fire TV / Android TV that signs in with an **Xtream Codes** account.
It is only a player: it ships with no channels or playlists.

## Features

**Live TV**
- Xtream Codes login (server, username, password); account expiry and connection count shown in Settings.
- Channel groups, plus automatic *Favourites* and *All channels* groups.
- Channel list with logos, the programme on now (with a progress bar) and the next one.
- Full-screen player (Media3 ExoPlayer) with automatic reconnect on stream drops.
  - ▲ / ▼ — change channel (direction can be swapped in Settings)
  - OK or ◀ — channel list overlay with what's on
  - ▶ or Info — now/next info bar
  - Number keys — type a channel number
  - ☰ Menu — previous channel, start over, record, audio & subtitles, multi-view, picture-in-picture, favourite
  - ⏪ Rewind — start the current programme from the beginning (catch-up channels)
  - ⏯ — pause / resume
- Stream format switch: MPEG-TS or HLS.

**TV guide (EPG)**
- Downloads the provider's XMLTV guide (`xmltv.php`), plain or gzipped, every 12 hours or on demand.
- Extra XMLTV URLs can be added in Settings; they are merged with the provider's guide.
- Grid guide: 2-hour window that scrolls in 30-minute steps when you move past the right edge.
- OK on a programme: now = watch, past = catch-up, future = record. Hold OK for all options.
  Programmes set to record are marked ●.

**Catch-up**
- For channels the provider archives (`tv_archive`), past programmes play from the guide, and the
  current programme can be restarted from the live player. Uses the server's time zone from the login reply.

**Recording**
- Record the current programme from the live player, or schedule any future programme from the guide.
- Recordings run in a background service with a notification, keep going if the stream drops, survive the app
  being closed, and are re-armed after the Fire TV restarts. Saved as `.ts` files on the device.
- *Recordings* tab: play (with resume), stop, cancel, delete; free space shown.
- A recording uses one of your account's connections.

**Multi-view**
- 2 or 4 channels on screen. The focused screen has the sound; OK picks its channel; ☰ switches 2/4.
  How many streams play smoothly depends on the device's decoders and your connection limit.

**Picture-in-picture**
- On devices that support it, pressing Home while watching live TV keeps it in a small window
  (can be switched off in Settings), or choose it from the ☰ menu.

**Playlist editor** (edits are stored separately, so a playlist refresh never wipes them)
- Groups: rename, hide/show, reorder.
- Channels: rename, move to another group, reorder, hide, favourite.
- **EPG editing per channel:** link the channel to any channel in the loaded guide (searchable, with what's on
  now), revert to the provider's id or switch the guide off, and shift its times by ±15 min / ±1 h.

**Movies and TV series**
- Categories, poster grid, search, details and resume where you stopped.
- Series: seasons, episodes, resume per episode, and the next episode plays automatically.
- **English only filter**, on by default. While it is on, only titles whose **name or category** contains, as a
  separate word, the upper-case tag `EN` or `ENG`, or the word `English` (any case), appear and can be played:
  `EN - Inception`, `|ENG| Heat`, `[EN] Gladiator`, `Frozen 4K-EN`, or anything in categories such as
  `EN | Action` or `English Movies`. Words that merely contain the letters (`THE END`, `ENGINE`, `ENGLAND`)
  and lower-case `en`/`eng` do **not** count. Turn it off on the Movies/Series screens or in Settings.
- Player keys: OK = play/pause, ◀ ▶ = seek 10 s (hold for 1 min), ▼ = audio & subtitles, ⏭ = next episode.

**Parental control**
- Set a PIN, then lock any live group, movie category or series category; optionally lock Settings and the
  Playlist editor. Locked content is hidden from *All* lists until the PIN is entered (until the app restarts
  or you choose *Lock again now*).

**Backup & restore**
- Saves settings, favourites, playlist edits, guide fixes and locks (never the password) to
  `Download/tellybox-backup.json` and the app's own folder.
- Restore from the device, or from a web link to the backup file (useful when moving to another Fire TV).

## Installing on a Fire TV Stick

1. On the Fire TV: *Settings → My Fire TV → Developer options* → turn on **Install unknown apps** for the
   app you will use to install (or **ADB debugging** for the adb method).
   If Developer options is hidden: *Settings → My Fire TV → About*, click the device name 7 times.
2. Install `dist/Tellybox-0.2.0.apk` one of these ways:
   - **Downloader app** (from the Amazon Appstore): enter a direct download link to the APK
     (for example a GitHub release asset or a cloud-storage direct link).
   - **adb** from a computer on the same Wi-Fi:
     `adb connect <fire-tv-ip>:5555` then `adb install -r dist/Tellybox-0.2.0.apk`
     (the IP is in *Settings → My Fire TV → About → Network*).
   - A "send files to TV" app on your phone, then open the APK with a file manager on the TV.
3. Open **Tellybox** from *Your Apps & Channels*, then sign in with your Xtream server URL, username and password.

## Building

Requirements: JDK 17+, Android SDK (platform 35, build-tools 35).

```
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleRelease          # APK: app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest        # tests + screenshots in app/build/screenshots
```

Release signing reads `keystore.properties` (storeFile, storePassword, keyAlias, keyPassword).
**Keep `tellybox-release.jks` and `keystore.properties` safe and private**: an update only installs over the
existing app if it is signed with the same key. Without the file, the build falls back to the debug key.

## Project layout

```
app/src/main/java/com/tellybox/app/
  data/Xtream.kt       Xtream Codes API client (streams large lists, never loads them whole)
  data/Xmltv.kt        Streaming XMLTV parser (gzip aware, time-zone aware)
  data/Db.kt           Room database: playlist, edits, guide, movies
  data/Repository.kt   Loading, refresh, edits, now/next queries
  data/Language.kt     The EN / ENG / English rule used by the movie and series filter
  data/Recorder.kt     Recording service, alarms and boot receiver
  data/Backup.kt       Backup file locations
  ui/                  Compose for TV screens: Login, Home, Live, Guide, Movies & Series, Recordings,
                       Editor, Settings, Players, Multi-view
app/schemas/           Room database schemas (used to upgrade the database without losing edits)
app/src/test/          Robolectric tests against a fake Xtream server + screenshot renderer
```
