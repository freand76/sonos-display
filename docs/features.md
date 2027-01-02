# Features

[← Back to the README](../README.md)

## Idle screen

When the selected room does not play, the frame shows a random album
cover from your Sonos music library, zoomed to fill the screen and
darkened, with a 24-hour clock on top.

- **Play an album:** tap the screen. A card offers to play the album
  shown in the selected room. It replaces the room's queue and plays in
  album order, with shuffle and repeat off. The card's lower row offers
  to resume what the room played before.
- **Play from a track:** the list button on the cover shows the album's
  tracks. Tap one to play the whole album from that track.
- **Another album:** drag sideways for a new cover, or tap
  **Another album** on the card.
- **All albums:** drag up for a scrollable grid of all albums,
  sorted by artist. The cover follows the finger. A letter strip down
  the side jumps to the artists of a letter.
- **One artist:** tap an artist's name on the card or on the now-playing
  screen to see only their albums.
- **Album finished:** when an album plays to the end of the queue, its
  cover stays with an offer to play it again, from the start or from any
  of its tracks.

### Clock

Large in the middle or small in the bottom-left corner, in five styles:
glowing nixie tubes, thin numerals, red LEDs, flip cards or plain
numerals. It can also show on the now-playing screen, always small and
bottom-left.

### Your photos

Instead of album covers, the idle screen can show your own photos, one
by one in file-name order. Photos close to the screen's shape fill it;
portrait, square and panorama photos are shown whole over a blurred copy
of themselves. Photos are turned upright as the camera recorded them.

- **Tap a photo** to continue what the room last played, or to pick an
  album. When an album played to its end, the photos come back at once
  and a tap offers to play it again.
- **Drag sideways** to bring in a random album cover to play. The photos
  return when nothing is played or touched for a while.
- **Drag up** for the album grid, and **down** for the rooms, as with
  covers.
- **Close the play card** with its X, or a tap beside it, to go straight
  back to the photos.

The photos live in `Pictures/SonosDisplay` on the frame. Upload and
delete them in the web settings, or copy them with `adb`
([Installing](installing.md#your-photos)).

## Now playing

While the selected room plays: its cover art, title, artist, album and
progress. Albums from the queue show where you are ("track 3 of 12").
Radio shows the station logo, the station and programme, and the current
song when the station sends it. SiriusXM channels show the song's own
cover in place of the logo.

- **Controls:** tap the screen for play/pause, previous, next and volume
  for the room's group. They can also be shown always.
- **Tracks:** with the controls shown, the list button on the cover
  shows the playing album's tracks to jump to another. It is there for
  music played from the queue, not for radio, TV, line-in or Spotify
  Connect.
- **Browse while playing:** the back arrow, or a drag sideways or up,
  goes to the idle screen to look at covers and the album grid. The
  now-playing screen returns after 30 seconds without a touch, or with a
  tap on the playing cover.
- **Back to idle:** a set time after the music pauses or stops.

## Rooms and groups

Follow a room, and the display shows whatever that room plays, also when
it is grouped with other rooms. Joining and leaving groups is picked up
within a few seconds. The room list shows groups, e.g.
*Kitchen (grouped with Living room) · playing*.

### Rooms panel

Drag down on the idle or the now-playing screen for the rooms panel. It
lists every room, the followed one first.

- **Group rooms:** tap a room to play the followed room's music there
  too, and tap it again to take it out. The followed room always stays.
  A room that plays something else says so, as joining stops it.
- **Volume:** a slider for each room in the group, and with more than
  one room a slider for the whole group, which keeps the rooms' volumes
  in proportion. The other sliders move along as you drag.
  A stereo pair or home theatre is one room.
- **Close it** with the × button, a swipe up, or by leaving it for 30
  seconds.

## Album collection (My Sonos)

Without a music library on the speakers, the frame uses **My Sonos** as
its albums: the albums, playlists and radio stations you add there in the
Sonos app, from Spotify or any other service, show up on the frame
within a few minutes, and disappear when removed.

- **Choose what shows:** under **Settings → Albums**, check the music
  library, and the albums, playlists and stations in My Sonos. Playlists
  and stations get their own sections at the end of the grid; idle
  covers are always albums.
- **Add from Spotify:** in the web settings, under **Album collection**,
  paste the link of a Spotify album or playlist (Share → Copy link). The
  frame adds it to My Sonos, so it is in the Sonos app too.
- **Remove:** favorites can be removed in the web settings as well.

When the frame moves to another Sonos system, choose a room there: the
frame then forgets the old system's albums and covers by itself. Photos
you uploaded stay.

Albums and playlists from a service play in their own order: the
speakers do not list their tracks. Sonos playlists, the ones saved in the
Sonos app, are not shown.

## Settings

On the frame (the gear, bottom-right) and in the web settings:

| Section | Settings |
|---|---|
| Sonos room | The room to follow |
| Wi-Fi | The connection, and a button to Android's Wi-Fi screen |
| Web settings | Turn the web settings on or off |
| Updates | The installed version, and installing a newer one |
| Frame | Restart the whole frame (on frames that give apps root) |
| Albums | What the album grid shows |
| Idle covers | Album covers or your photos, how often they change, how much they are darkened |
| Clock | When it shows, its size and its style |
| Display | Orientation (landscape or portrait, optionally upside down), brightness, how long after a pause it goes idle, when the playback controls show, corner rounding, and the off hours |

### Web settings

The same settings in a browser on any phone or computer on the network,
with a live preview of the screen, and tabs for the album collection and
your photos. Turn them on under **Settings → Web settings** and open the
address shown there, e.g. `http://192.168.1.10:8080`. Off by default.

<img src="screenshots/web-settings.jpg" alt="Web settings in a browser: a live preview of the frame's screen, the room list and the album choices" width="380">

There is no password: anyone on the network can change the settings and
play music while they are on.

### Off hours

At night the idle screen goes black with the backlight at its minimum.
Music that plays is still shown, and a tap shows the idle screen for 30
seconds.

## Other

- **Speakers lost:** a warning sign in the top-right corner while the
  speakers cannot be reached. A spinner shows when a tap or swipe waits
  on them for more than a moment.
- **Updates:** **Settings → Updates** installs new releases from GitHub
  ([how](installing.md#updates)).
- **Any screen size:** the screens are drawn for 1280×800 (800×1280 in
  portrait) and scaled to fit the actual screen.
- **Screen edges:** rounded corners and a soft fade along the edges hide
  uneven backlight at the panel's edges.
- **Home screen:** the app replaces the frame's own photo app, so the
  frame starts straight into it.
