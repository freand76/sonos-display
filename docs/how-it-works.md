# How it works

[← Back to the README](../README.md)

## Talking to Sonos

The app talks to the speakers directly, on the local network:

- **Finding them:** an SSDP multicast search for Sonos `ZonePlayer`
  devices.
- **Controlling them:** UPnP/SOAP calls on port 1400, to the group
  coordinator of the selected room, since group members only point at
  it. The rooms panel is the exception: a room joins or leaves a group,
  and gets its own volume, by a call to that room's speaker.
- **Following them:** every 2 seconds the app reads what the room's group
  plays. It notices when rooms join or leave a group, and when a speaker's
  IP address changes. The room is stored by its speaker's UUID.

No Sonos account, cloud service or extra server is involved. The only
internet traffic is album art from streaming services, Spotify's public
pages for added links, and GitHub for updates.

## The code

Source files are under `app/src/main/java/se/sonosdisplay/`.

| File | Role |
|---|---|
| `sonos/SonosDiscovery.kt` | The SSDP search for speakers |
| `sonos/SonosApi.kt` | SOAP calls: groups, playback state, track and media info, controls, volume, the music library, My Sonos, and playing albums and stations |
| `sonos/RoomFinder.kt` | The rooms and their groups, for both settings pages |
| `sonos/RoomGroups.kt` | The rooms panel's rooms, and what brings a room into the followed room's group or out of it |
| `sonos/PlaybackMonitor.kt` | Follows the selected room's group coordinator |
| `sonos/ShareLink.kt` | Spotify share links: what Sonos plays them with, and their title, artist and cover |
| `MainActivity.kt` | The home screen: idle and now-playing modes, taps, swipes and drags |
| `RoomsPanel.kt` | The rooms panel: grouping rooms and their volumes |
| `IdleCovers.kt` | Idle covers from the library, the album collection or your photos |
| `Household.kt` | Forgets the covers, the collection and the Spotify account number when the frame moves to another Sonos system |
| `AlbumCollection.kt` | The album collection: follows My Sonos, with covers saved on the frame |
| `PlayPrompt.kt` | The card that offers to play an album, to play a finished one again, or to continue |
| `PlayingTracks.kt`, `QueueAlbum.kt` | The playing album's tracks, "track x of y", and when the album has ended |
| `TrackList.kt` | The track lists on the card and on the now-playing cover |
| `AlbumGrid.kt`, `AlbumThumbs.kt` | The grid of all albums, and its covers cached in memory and on disk |
| `AlbumShelf.kt`, `LetterIndex.kt` | Album order with playlists and stations last, and the A–Z strip |
| `Bitmaps.kt` | Loading images: turned upright, fitted to the screen |
| `ClockView.kt`, `ScreenMaskView.kt` | The clock in its styles, and the corner and edge mask |
| `Scaler.kt` | Scales the layouts to the screen size |
| `Busy.kt`, `Ui.kt` | The spinner, and small view helpers |
| `SettingsActivity.kt` | The settings screen on the frame |
| `Prefs.kt` | All settings |
| `Updater.kt` | Finds the latest GitHub release, downloads and checks it, and opens the installer |
| `web/WebServer.kt`, `assets/web/index.html` | The web settings: a small HTTP server (NanoHTTPD) with a JSON API, and the page it serves |
| `web/CollectionApi.kt` | The web settings' album collection: entries, Spotify links, adding and removing |

## Web settings API

The web settings page uses a small JSON API on port 8080, which other
tools can use as well:

| Request | |
|---|---|
| `GET /api/status` | Mode, room, what plays, the version and Wi-Fi |
| `GET /api/settings`, `POST /api/settings` | All settings; a POST sets those in its JSON body |
| `GET /api/rooms` | The rooms and their groups |
| `GET /api/covers`, `POST /api/covers` | Your photos; a POST uploads one in the form field `file` |
| `DELETE /api/covers/<name>` | Deletes a photo |
| `POST /api/reboot` | Restarts the frame, where the app has root |

See `web/WebServer.kt` for the full list.

## Android 6 notes

- `minSdk` is 23 so the app installs on Android 6; `targetSdk` is 30.
- Adaptive launcher icons need API 26, so `res/mipmap-anydpi/` has a
  plain fallback.
- `logcat --pid` and `pidof` do not work on Android 6; `make logcat`
  finds the process with `ps`.
- Blur mask filters need software rendering before API 28, so the clock
  view uses a software layer.
- Android 6 trusts only certificate authorities from 2016, while
  GitHub's downloads, Spotify's pages and the covers of streaming
  services may chain to newer roots. The app carries the current roots
  of the large public CAs (`res/raw/extra_roots.pem`, from Mozilla's
  list: Let's Encrypt, DigiCert, GlobalSign, Google, Sectigo, Amazon)
  and trusts them for all HTTPS, after the system's own. A host whose
  CA is in neither still fails: its covers are left out, and adding its
  share links fails. To add a root, append its PEM from a current
  system's certificate store with a comment line naming it.

## Newer Android

The app also runs on newer Android: on Android 13 the screens, the
Sonos parts and photo uploads were tried. Expected differences there:

- the Wi-Fi name may show as unknown, as Android 10 and newer hide it
  from apps without location permission;
- photos copied to the frame some other way than the web settings may
  not be deletable from the web settings;
- the restart button only works where the app has root.
