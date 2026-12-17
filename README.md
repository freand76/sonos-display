# Sonos Display

Turns a cheap Android Wi-Fi photo frame into a "now playing" display for a
Sonos system.

**[Download the latest release](https://github.com/freand76/sonos-display/releases/latest)**
(signed APK, Android 6.0 or newer)

| Idle | Now playing |
|---|---|
| ![Idle screen: an album cover with a glowing clock](docs/screenshots/idle.jpg) | ![Now playing: track details, "track 20 of 24", playback controls and cover art](docs/screenshots/playing.jpg) |
| **Tap a cover to play its album** | **Choose a track** |
| ![Play prompt: the album cover with a play button, and the paused track to continue](docs/screenshots/play-album.jpg) | ![The album's tracks over the cover, the playing one marked](docs/screenshots/tracks.jpg) |
| **Browse all albums** | **Settings** |
| ![Album grid sorted by artist, with an A–Z strip at the side](docs/screenshots/album-grid.jpg) | ![Settings screen](docs/screenshots/settings.png) |

- **Idle:** a random album cover from your Sonos music library, zoomed to
  fill the screen and darkened, with a 24-hour clock on top: large in
  the middle or small in the bottom-left corner, as glowing nixie
  tubes, thin or plain numerals, red LEDs or flip cards. It can also
  show on the now-playing screen. Tap the screen to play the album of the cover shown in the
  selected room (it replaces the room's queue and plays in album order,
  with shuffle and repeat off), to resume what the room
  played before, or to pick another album. The list button on the
  cover shows the album's tracks: tap one to play the whole album from
  that track. Drag sideways for a new
  cover, or up or down for a scrollable grid of all albums to choose
  from; the cover follows the finger. A letter strip down the side of the
  grid jumps to the artists of a letter, and tapping an artist's name in
  the play prompt or on the now-playing screen shows only their albums.
  Optionally the idle screen shows your own photos from a folder
  instead (for example an SD card), changing at the same interval; a
  tap on a photo offers to continue what the room last played, a
  sideways drag brings in a random album cover to play, and the
  photos return when nothing is played or touched for the pause grace
  period.
- **Album collection:** without a music library on the speakers, the
  albums, playlists and radio stations in My Sonos, from Spotify or any
  other service, are the frame's albums; Spotify links can also be
  added in the web settings. Check boxes choose what the grid shows:
  the library, and the albums, playlists and stations in My Sonos.
  Playlists and stations get their own sections at the end of the
  grid; idle covers are always albums.
- **Now playing:** while the selected room plays, its cover art, title,
  artist, album and progress. Radio shows the station logo, the station and
  programme, and the current song when the station sends it. Albums from
  the queue show where you are in them ("track 3 of 12"). It returns to
  the idle screen a configurable time after playback pauses or stops.
- **Album finished:** when an album plays to the end of the queue, its
  cover stays on the idle screen with an offer to play it again, from the
  start or from any of its tracks, or to pick another album.
- **Playback controls:** play/pause, previous, next and volume for the
  room's group, shown after a tap on the now-playing screen or always.
  A back arrow goes to the idle screen: while music plays,
  covers and the album grid can be browsed there, and the now-playing
  screen comes back after 30 seconds without a touch or a tap on the
  playing cover. Dragging sideways or up and down on the now-playing
  screen starts browsing the same way. With the controls shown, the list
  button on the cover shows the playing album's tracks to jump to
  another; it is there for music played from the queue, not for radio,
  TV, line-in or Spotify Connect.
- **Groups:** follow a room and the display shows whatever that room plays,
  also when it is grouped with other rooms; joining and leaving groups is
  picked up within a few seconds.
- **Speakers lost:** a warning sign in the top-right corner while the
  speakers cannot be reached; a spinner shows when a tap or swipe waits
  on them for more than a moment.
- **Settings** on the frame itself: room, Wi-Fi, idle cover source and
  interval, how much the covers are darkened, the clock (on or off,
  size, style and whether it shows while music plays), pause
  grace period, playback controls, corner rounding, orientation (landscape
  or portrait, optionally upside down), brightness and off hours, and
  a button that restarts the frame (on frames that give apps root;
  also in the web settings).
- **Web settings:** optionally, the same settings in a browser on any
  phone or computer on the network, with a live preview of the screen,
  and tabs for the album collection and for uploading idle images. Off
  by default.
- **Off hours:** at night the idle screen goes black with the backlight
  at its minimum. Music that plays is still shown, and a tap shows the
  idle screen for 30 seconds.
- **Any screen size:** the screens are drawn for 1280×800 (800×1280 in
  portrait) and scaled to fit the actual screen.
- The app replaces the frame's own photo app as the home screen, so the
  frame boots straight into it.

Sonos is controlled locally over the speakers' UPnP/SOAP interface on port
1400: no Sonos account, cloud service or extra server is needed.

## Hardware

Developed and tested on a **Dragon Touch 10.1" WiFi** photo frame (made by
Joyhong, model name "Classic10"): Allwinner A33, 1 GB RAM, Android 6.0.1
(API 23), 1280×800 landscape panel. It ships with the WaoPhoto frame app and
exposes `adb` over Wi-Fi on port 5555, with a root shell.

Other Android 6+ frames with `adb` access should work too, whatever their
screen size; the layout scales to fit, e.g. a 1024×600 frame.

## Download

Signed APKs are attached to each
[release](https://github.com/freand76/sonos-display/releases); the newest
is always at
[releases/latest](https://github.com/freand76/sonos-display/releases/latest).
A newer
release installs over an older one and keeps the settings. From 1.3.0 on,
the frame can also update itself from **Settings → Updates** (see
[Using it](#using-it)). Builds of every
commit on `main` are under the repository's
[Actions](https://github.com/freand76/sonos-display/actions) tab.

## Building

To build the app yourself, you need:

- `make`, `adb` and a JDK 17 or newer to start Gradle (Gradle downloads the
  JDK 25 toolchain it builds with by itself).
- The Android SDK with **platform 30** (Android 11) and build tools, e.g.
  from Android Studio's SDK Manager or the command-line tools.
- `local.properties` in the repository root pointing at the SDK (Android
  Studio creates it), or `ANDROID_HOME` set:

  ```properties
  sdk.dir=/path/to/Android/Sdk
  ```

Build the debug APK:

```bash
make build      # app/build/outputs/apk/debug/app-debug.apk
```

Run the tests:

```bash
make test       # unit tests
make check      # unit tests and lint, as GitHub runs them
```

The targets that install the app (`sideload`, `run`, `frame-run`,
`frame-release`) run the unit tests first and stop if one fails.

The Makefile uses `$HOME/Android/Sdk/platform-tools/adb`; override with
`make ... SDK_ROOT=/path/to/Android/Sdk` or `ADB_BIN=adb`.

Working on it with an AI agent? Point it at [AGENTS.md](AGENTS.md).

## Installing on a photo frame

### 1. Connect to the frame with adb

Find the frame's IP address (in your router, or in the frame's own Wi-Fi
settings) and check that adb answers on port 5555:

```bash
make frame-connect FRAME_IP=192.168.1.10
make devices
```

If the frame does not answer, enable *Developer options → USB/Wi-Fi
debugging* if the frame has them, or connect it with a USB cable and run
`adb tcpip 5555` once.

All adb targets below take `SERIAL=<ip>:5555` (and `FRAME_IP=<ip>` for the
`frame-*` targets). It is easiest to export them once:

```bash
export FRAME_IP=192.168.1.10 SERIAL=192.168.1.10:5555
```

### 2. Install and start the app

```bash
make frame-run
```

This tests and builds the app, installs it, grants its permissions (storage, and
"draw over other apps" for the Wi-Fi back button, using `appops`) and
starts it.

To install a downloaded release APK instead (with its version in the
file name, e.g. `SonosDisplay-1.2.1.apk`):

```bash
adb -s $SERIAL install -r -g SonosDisplay-<version>.apk
adb -s $SERIAL shell appops set se.sonosdisplay SYSTEM_ALERT_WINDOW allow
```

A release APK and a debug build you made yourself are signed with
different keys, so one does not install over the other: uninstall the app
first (`make uninstall`), which also clears its settings.

### 3. Pick the Sonos room

Tap the gear in the bottom-right corner (or press the frame's Menu/Enter key
if it has one). The app searches the network for Sonos speakers; select the
room to follow and tap **Done**.

### 4. Make it the frame's home screen

```bash
make frame-home
```

This starts the app and disables the frame's stock photo app and its
firmware updater, so the app becomes the home screen and the frame boots
into it. The updater is disabled so a firmware update cannot undo the setup.
For the Classic10 these are `com.waophoto.smartframe` and
`com.waophoto.fota`; on another frame, list its packages with
`adb shell pm list packages` and pass them as
`make frame-home STOCK_APPS="com.vendor.frame com.vendor.ota"`.

Reboot the frame (`adb -s $SERIAL shell reboot`) to check that it starts
into the app.

To undo, re-enable the stock apps (they keep their photos and settings):

```bash
make frame-restore
```

Disabling system apps needs adb with root (or shell) rights, which the
Classic10 has.

### 5. Optional: set the frame's network hostname

On Android 6 the DHCP hostname is `android-<id>` unless the
`net.hostname` property is set at boot. With a root adb shell it can be set
in `/system/build.prop`. Back the file up first:

```bash
adb -s $SERIAL pull /system/build.prop build.prop.orig
adb -s $SERIAL shell 'mount -o remount,rw /system &&
  printf "\nnet.hostname=sonos-display\n" >> /system/build.prop &&
  mount -o remount,ro /system'
adb -s $SERIAL shell reboot
```

Do **not** turn Wi-Fi off and on from an adb shell over Wi-Fi to apply it:
the shell dies with the connection before Wi-Fi comes back, and the frame
stays offline until Wi-Fi is turned on by hand. Rebooting is safe.

### 6. Optional: idle covers from a folder

By default idle covers come from the Sonos music library. To use your own
images instead, copy them to the frame and select **Settings → Idle covers
→ Your images**:

```bash
make push-covers COVERS=/path/to/images   # copies to /sdcard/Pictures/SonosDisplay
```

The folder is fixed: `Pictures/SonosDisplay` is where Android 11 and
newer still let the app save uploaded images. Images in the folder of
earlier versions (`SonosDisplay/images`) must be moved there by hand.
An empty or unreadable folder falls back to the library. The images are shown
one by one in file-name order, then from the first again, turned
upright as the camera recorded. Photos close to the screen's shape fill
it; portrait, square and panorama photos are shown whole over a blurred
copy of themselves. Dragging sideways brings in
a random album cover to play instead (the photos return after the "Back
to idle after pause" time without a touch), and up or down the album
grid, as with library covers. With the web settings on, images can also be uploaded and
deleted from a browser, under **Images**.

### 7. Optional: an album collection

Without a music library, the frame uses **My Sonos** as its album
collection: the albums, playlists and stations you add there in the
Sonos app show up on the frame by themselves within a few minutes, and
disappear when removed. Under **Settings → Albums**, check what the
grid shows: the music library, and the albums, playlists and radio
stations in My Sonos. All are on at first. Sonos playlists, the ones
saved in the Sonos app, are not shown.

A Spotify album or playlist can also be added from the web settings:
under **Album collection**, paste its link (Share → Copy link in
Spotify). The frame adds it to My Sonos, so it is in the Sonos app too.
Favorites can be removed there as well. The frame saves every cover, and for Spotify albums reads the
artist from Spotify's public album page, so albums are filed by artist.

The speakers do not list the tracks of albums and playlists from a
service: those play in their own order without a track list. Adding
a link needs the speakers to know the Spotify account, which they show
once anything from Spotify has been played or added to My Sonos.

## Using it

- **Settings:** the gear button bottom-right, or the Menu/Enter key.
- **Wi-Fi:** *Open Wi-Fi settings* shows the system Wi-Fi screen. The
  Classic10 has no Back or Home key, so a **Back to Sonos Display** button
  floats over that screen.
- **Room list:** rooms in a group show who they are grouped with, e.g.
  *Kitchen (grouped with Living room) · playing*. Either room of a group
  shows the same music; the display follows the selected room when groups
  change.
- **Web settings:** turn on **Settings → Web settings**, then open the
  address shown there, e.g. `http://192.168.1.10:8080`, in a browser on
  the same network. Changes apply on the frame at once. There is no
  password: anyone on the network can change the settings and play music.
- **Updates:** **Settings → Updates → Check for update** asks GitHub for
  the latest release. When it is newer, *Download and install* fetches the
  APK, checks that it is Sonos Display, newer and signed with the same key,
  and opens Android's installer, which itself refuses an update not signed
  with the installed app's key: tap **Install**, then **Open**, and the app
  starts with the new version and its settings. As Android asks on the
  frame's screen, updates are not offered in the web settings. The
  installer needs *Unknown sources* allowed in Android's security settings,
  as it already is when the app was installed with adb. The settings screen
  and the web settings show the installed version at the top.
- **Screen edges:** rounded corners and a soft fade along all edges hide
  uneven backlight at the panel's edges; the rounding is adjustable.

## How it works

| File | Role |
|---|---|
| `sonos/SonosDiscovery.kt` | SSDP search for Sonos `ZonePlayer` devices |
| `sonos/SonosApi.kt` | SOAP calls: zone groups, transport state, track and media info, playback control, volume, music library browsing, Sonos favorites and playlists, and playing albums and stations |
| `sonos/RoomFinder.kt` | Lists the rooms and their groups, for both settings pages |
| `sonos/PlaybackMonitor.kt` | Polls the selected room's group coordinator every 2 s; re-resolves groups and IP addresses when they change |
| `IdleCovers.kt` | Random idle covers from the library, the album collection or a folder; albums without art are skipped |
| `AlbumCollection.kt` | The album collection: follows My Sonos, with covers saved on the frame |
| `MainActivity.kt` | The home screen: idle and now-playing modes, swipes and drags |
| `PlayPrompt.kt` | The card that offers to play an album, or a finished one again |
| `PlayingTracks.kt`, `QueueAlbum.kt` | The playing album's track list, "track x of y" and when the album has ended |
| `TrackList.kt` | The track lists in the play prompt and on the now-playing cover |
| `AlbumGrid.kt`, `AlbumThumbs.kt` | The grid of all albums, and its covers cached in memory and on disk |
| `AlbumShelf.kt`, `LetterIndex.kt` | Album order with playlists and stations last, and the A–Z strip beside the grid |
| `Busy.kt`, `Ui.kt` | The spinner, and small view helpers |
| `SettingsActivity.kt` | Room, Wi-Fi, cover and display settings, and updates |
| `Updater.kt` | Finds the latest GitHub release, downloads and checks its APK, and opens the installer |
| `ClockView.kt`, `ScreenMaskView.kt` | The clock in its styles, and the corner/edge mask |
| `Scaler.kt` | Scales the layouts to the screen size |
| `web/WebServer.kt`, `assets/web/index.html` | The web settings: a small HTTP server (NanoHTTPD) with a JSON API, and the page it serves |
| `web/CollectionApi.kt` | The web settings' album collection: entries, Spotify links, adding and removing |
| `sonos/ShareLink.kt` | Spotify share links: what Sonos plays them with, and their title, artist and cover |

Source files are under `app/src/main/java/se/sonosdisplay/`. The selected
room is stored by its speaker's UUID, so changing IP addresses are handled.
Playback is always read from the room's group coordinator, since group
members only point at it.

## Releases

Every push runs the unit tests and lint, then builds a signed release APK
with GitHub Actions (`.github/workflows/build.yml`); nothing is built when
a test or lint fails. Pushing a tag `vX.Y.Z` also publishes it as
a GitHub release. The signing key lives in the repository secrets
`KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and
`SIGNING_KEY_PASSWORD`. Without them the release APK is unsigned.

## Make targets

| Target | What it does |
|---|---|
| `test`, `check` | Run the unit tests; `check` adds lint |
| `build` | Build the debug APK |
| `release` | Test, then build the release APK (signed when `SIGNING_*` is set) |
| `run` | Test, build, install and launch on `SERIAL` |
| `frame-connect`, `frame-disconnect` | adb connect/disconnect `FRAME_IP:5555` |
| `frame-run` | Connect, test, build, install and launch on the frame |
| `frame-release` | Test, build and install the release APK on the frame |
| `frame-home`, `frame-restore` | Make the app the home screen / restore the stock frame app |
| `push-covers` | Copy `COVERS` (default `./covers`) to the frame |
| `logcat` | Stream the app's log |
| `screenshot` | Save the screen to `screenshot.png` |
| `uninstall` | Remove the app |
| `emulator`, `wait`, `avds`, ... | Android emulator helpers (`AVD=<name>`) |

Run `make` for the full list.

## Android 6 notes

- `minSdk` is 23 so the app installs on Android 6; `targetSdk` is 30.
- Adaptive launcher icons need API 26, so `res/mipmap-anydpi/` has a plain
  fallback.
- `logcat --pid` and `pidof` do not work on Android 6; `make logcat` finds
  the PID with `ps`.
- Blur mask filters need software rendering before API 28, so the clock
  view uses a software layer.
- Android 6 trusts only certificate authorities from 2016; album art served
  over HTTPS from a newer CA cannot be loaded and is left out. GitHub's
  release downloads need ISRG Root X1 (Let's Encrypt), which Android added
  in 7.1, so the app carries that one root (`res/raw/isrg_root_x1.pem`)
  and trusts it for updates, besides the system's.

## Troubleshooting

- **No speakers found:** the frame must be on the same network as the
  speakers, and the network must pass multicast (SSDP) between them.
- **Warning sign top-right:** the frame has lost the speakers; it keeps
  searching and the sign goes away once they answer again.
- **Logs:** `make logcat` shows what the app sees (`PlaybackMonitor`,
  `IdleCovers`).
- **Frame stuck on the Wi-Fi screen:** tap the floating back button; if it is
  missing, run `make sideload-only` (it grants the overlay permission) and
  `make launch`.

## Thanks

Thanks to Wes Bos and the contributors of
[wesbos/photo-frame-dashboard](https://github.com/wesbos/photo-frame-dashboard)
for their notes on taking over Android photo frames: getting `adb` and root,
replacing the vendor app and running your own app on them. If your frame
does not expose `adb` like the Classic10 does, start there.

## License

MIT, see [`LICENSE`](LICENSE).
