# Installing

[← Back to the README](../README.md)

## Hardware

Developed and tested on a **Dragon Touch 10.1" WiFi** photo frame, made
by Joyhong as model "Classic10":

| | |
|---|---|
| Processor | Allwinner A33, 1 GB RAM |
| Android | 6.0.1 (API 23) |
| Screen | 1280×800, landscape |
| Stock app | WaoPhoto |
| Access | `adb` over Wi-Fi on port 5555, with a root shell |

Other frames with Android 6 or newer and `adb` access should work too,
whatever their screen size: the layout scales to fit, e.g. a 1024×600
frame. If your frame does not give `adb` access as easily, see
[Taking over a photo frame](frame-takeover.md).

## What you need

- The frame on the same network as the Sonos speakers. The network must
  pass multicast between them, which home networks do.
- A computer with `adb` (Android platform tools), and `make` if you use
  the Makefile.
- The app: a [release APK](https://github.com/freand76/sonos-display/releases/latest),
  or a build of your own ([Building](building.md)).

## 1. Connect to the frame

Find the frame's IP address, in your router or in the frame's Wi-Fi
settings, and check that `adb` answers on port 5555:

```bash
make frame-connect FRAME_IP=192.168.1.10
make devices
```

If the frame does not answer, turn on *Developer options → USB/Wi-Fi
debugging* if the frame has them, or connect it with a USB cable and run
`adb tcpip 5555` once.

The `make` targets take `SERIAL=<ip>:5555`, and the `frame-*` targets
`FRAME_IP=<ip>`. It is easiest to export them once:

```bash
export FRAME_IP=192.168.1.10 SERIAL=192.168.1.10:5555
```

## 2. Install the app

**A release APK** (the version is in the file name):

```bash
adb -s $SERIAL install -r -g SonosDisplay-<version>.apk
adb -s $SERIAL shell appops set se.sonosdisplay SYSTEM_ALERT_WINDOW allow
```

**Or your own build**, tested, built, installed and started in one go:

```bash
make frame-run
```

Both grant the app its permissions: storage, and "draw over other apps"
for the back button over the Wi-Fi screen.

A release and a build of your own are signed with different keys, so one
does not install over the other. Uninstall first (`make uninstall`),
which also clears the settings.

## 3. Pick the Sonos room

Tap the gear in the bottom-right corner, or press the frame's Menu/Enter
key if it has one. The app searches the network for Sonos speakers:
select the room to follow and tap **Done**.

## 4. Make it the home screen

```bash
make frame-home
```

This starts the app and disables the frame's stock photo app and its
firmware updater, so the frame starts straight into Sonos Display. The
updater is disabled so a firmware update cannot undo the setup.

For the Classic10 these are `com.waophoto.smartframe` and
`com.waophoto.fota`. On another frame, list its packages with
`adb shell pm list packages` and name them:

```bash
make frame-home STOCK_APPS="com.vendor.frame com.vendor.ota"
```

Restart the frame (`adb -s $SERIAL shell reboot`) to check that it starts
into the app. To undo, enable the stock apps again; they keep their
photos and settings:

```bash
make frame-restore
```

Disabling system apps needs `adb` with root or shell rights, which the
Classic10 has.

## Updates

New releases install from the frame itself, keeping the settings:

1. **Settings → Updates → Check for update** asks GitHub for the latest
   release.
2. **Download and install** fetches it and checks that it is Sonos
   Display, newer, and signed with the same key.
3. Android's installer opens: tap **Install**, then **Open**.

The installer needs *Unknown sources* allowed in Android's security
settings, as it already is when the app was installed with `adb`.
Updates are only offered on the frame, not in the web settings, because
Android asks on the frame's screen.

From a computer, a newer release APK also installs over an older one
with `adb install -r`.

## Your photos

To show your own photos when nothing plays, select **Settings → Idle
covers → Your images**, and put the photos in `Pictures/SonosDisplay`
on the frame:

- **From a browser:** turn on the web settings and use the **Images** tab
  to upload and delete photos.
- **With adb:**

  ```bash
  make push-covers COVERS=/path/to/photos   # copies to /sdcard/Pictures/SonosDisplay
  ```

The folder is fixed: `Pictures` is where newer Android still lets the
app save uploaded photos. Photos from the folder of earlier versions
(`SonosDisplay/images`) must be moved there by hand. Without any photos
the frame shows album covers.

## My Sonos instead of a music library

Without a music library on the speakers, the frame uses the albums,
playlists and radio stations in **My Sonos**. Nothing needs installing:
add them in the Sonos app, or paste Spotify links in the web settings
under **Album collection**. See [Features](features.md#album-collection-my-sonos).

Adding a Spotify link needs the speakers to know the Spotify account.
They do once anything from Spotify has been played or added to My Sonos.

## Optional: the frame's network name

On Android 6 the frame shows up on the network as `android-<id>`. With
root, a better name can be set; see
[Taking over a photo frame](frame-takeover.md#network-name).
