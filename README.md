# Sonos Display

Turns a cheap Android Wi-Fi photo frame into a "now playing" screen for
Sonos, and a way to browse and play your whole music library without
picking up a phone.

**[Download the latest release](https://github.com/freand76/sonos-display/releases/latest)**
(signed APK, Android 6.0 or newer)

| Idle | Now playing |
|---|---|
| ![Idle screen: an album cover with a glowing clock](docs/screenshots/idle.jpg) | ![Now playing: track details, "track 20 of 24", playback controls and cover art](docs/screenshots/playing.jpg) |
| **Tap a cover to play its album** | **Choose a track** |
| ![Play prompt: the album cover with a play button, and the paused track to continue](docs/screenshots/play-album.jpg) | ![The album's tracks over the cover, the playing one marked](docs/screenshots/tracks.jpg) |
| **Browse all albums** | **Settings** |
| ![Album grid sorted by artist, with an A–Z strip at the side](docs/screenshots/album-grid.jpg) | ![Settings screen](docs/screenshots/settings.png) |

## Why

A music library on Sonos is easy to forget: the albums are only a few
taps away, but those taps are on a phone, in an app, in a list. This
frame puts the albums in the room instead. When nothing plays it shows a
random album cover, and one tap plays that album. When music plays it
shows what is playing, for anyone in the room, with the controls at hand.

## What it does

- **Shows what plays** in one Sonos room: cover, title, artist, album,
  progress and "track 3 of 12", or the station and programme for radio.
- **Suggests albums** when nothing plays: a random cover from your
  library with a clock on top. Tap it to play the album.
- **Browses all albums** in a grid sorted by artist, with an A–Z strip.
- **Plays from My Sonos** when there is no music library: albums,
  playlists and radio stations, and Spotify links added in a browser.
- **Shows your photos** instead of covers if you like, and still offers
  the music with a tap.
- **Controls playback:** play, pause, skip and volume for the room's
  group.
- **Groups rooms:** pull down to bring other rooms into the music, take
  them out again, and set each room's volume.
- **Can be set up from a browser** on any phone or computer on the
  network.
- **Goes dark at night**, and updates itself from GitHub.

Everything runs locally between the frame and the speakers: no Sonos
account, cloud service or extra server. See [all features](docs/features.md).

## Getting started

1. **Get a frame.** Developed on a Dragon Touch 10.1" WiFi frame (Joyhong
   "Classic10", Android 6.0.1). Other Android 6+ frames with `adb` work
   too. See [Hardware](docs/installing.md#hardware).
2. **Install the app** over Wi-Fi with `adb` and make it the frame's home
   screen. See [Installing](docs/installing.md).
3. **Pick a room:** tap the gear in the bottom-right corner and choose
   the Sonos room to follow.

## Using it

| To | Do |
|---|---|
| Play the album shown | Tap the screen, then the play button |
| Play from a certain track | Tap the screen, then the list button on the cover |
| See another album | Drag sideways |
| Browse all albums | Drag up |
| Group rooms, set their volume | Drag down |
| See one artist's albums | Tap the artist's name |
| Show the playback controls | Tap the now-playing screen |
| Browse while music plays | Tap the back arrow top-left; the playing screen returns after 30 s |
| Continue what was paused | Tap a photo, or use the lower row of the play card |
| Open the settings | Tap the gear bottom-right |
| Change settings from a browser | Turn on **Settings → Web settings**, then open the address shown |
| Update the app | **Settings → Updates → Check for update** |

The web settings show the frame's screen live, and hold the same
settings as the frame, the album collection and your photos:

<img src="docs/screenshots/web-settings.jpg" alt="Web settings in a browser: a live preview of the frame's screen, the room list and the album choices" width="380">

More in [Features](docs/features.md).

## Documentation

| Page | For |
|---|---|
| [Features](docs/features.md) | Everything the app does, screen by screen, and its settings |
| [Installing](docs/installing.md) | Putting the app on a frame, updates, your photos and My Sonos |
| [Taking over a photo frame](docs/frame-takeover.md) | `adb`, root, replacing the stock app, and what it means for security |
| [Building](docs/building.md) | Building, testing and releasing the app yourself |
| [How it works](docs/how-it-works.md) | How it talks to Sonos, the code, the web API, Android notes |
| [Troubleshooting](docs/troubleshooting.md) | When speakers are not found, the frame gets stuck, and more |

Working on it with an AI agent? Point it at [AGENTS.md](AGENTS.md).

## Thanks

Thanks to Wes Bos and the contributors of
[wesbos/photo-frame-dashboard](https://github.com/wesbos/photo-frame-dashboard)
for their notes on taking over Android photo frames: getting `adb` and
root, replacing the vendor app and running your own app on them.

## License

MIT, see [`LICENSE`](LICENSE).
