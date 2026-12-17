# Taking over a photo frame

[← Back to the README](../README.md)

Cheap Wi-Fi photo frames are Android tablets in a frame: an old Android,
a vendor photo app as the home screen, and often a cloud service behind
it. Sonos Display replaces that app. This page is about getting there on
a frame of your own, and about what it means for security.

The best collection of notes for many frames is
[wesbos/photo-frame-dashboard](https://github.com/wesbos/photo-frame-dashboard).
Start there if your frame is not the one this app was developed on.

## Getting adb

`adb` is the way in: installing the app, disabling the stock apps and
reading logs all go through it.

- **Over Wi-Fi:** some frames, like the Joyhong Classic10, answer on port
  5555 out of the box. Try `adb connect <frame-ip>:5555`.
- **Over USB:** connect the frame to a computer and run `adb devices`.
  Some frames only show up with a USB-A to USB-C cable, not USB-C to
  USB-C. Once connected, `adb tcpip 5555` turns on `adb` over Wi-Fi until
  the next restart.
- **Developer options:** if the frame shows Android's settings, tap
  *Build number* in *About* seven times, then turn on *USB debugging*.
  Some vendor apps have their own `adb` switch, e.g. under a "Beta" menu.

## Root

Many frames give root without asking: try `adb shell su -c id`. If it
prints `uid=0(root)`, you have root. Root is needed to:

- **disable** the stock apps, on frames where the shell user may not;
- **restart** the frame from the app's settings;
- **change system files**, such as the network name below.

Sonos Display works without root, except for the restart button.

## Replacing the stock app

Sonos Display is a home screen app. Once the stock photo app and its
firmware updater are disabled, Android starts Sonos Display at boot,
without asking:

```bash
adb shell pm list packages                # find the vendor's apps
adb shell su -c "pm disable com.vendor.frame"
adb shell su -c "pm disable com.vendor.ota"
```

`make frame-home STOCK_APPS="com.vendor.frame com.vendor.ota"` does this
for you ([Installing](installing.md#4-make-it-the-home-screen)).

Disabling keeps the apps and their data: `pm enable`, or
`make frame-restore`, brings them back. Disable the firmware updater
too, so an update cannot undo the setup.

Some frames also carry factory test apps with wide permissions. If one
is enabled and not needed, disable it the same way.

## Network name

On Android 6 the frame's network name is `android-<id>` unless the
`net.hostname` property is set at boot. With root it can be set in
`/system/build.prop`. Back the file up first:

```bash
adb -s $SERIAL pull /system/build.prop build.prop.orig
adb -s $SERIAL shell 'mount -o remount,rw /system &&
  printf "\nnet.hostname=sonos-display\n" >> /system/build.prop &&
  mount -o remount,ro /system'
adb -s $SERIAL shell reboot
```

Do **not** turn Wi-Fi off and on from an `adb` shell over Wi-Fi to apply
it: the shell dies with the connection before Wi-Fi comes back, and the
frame stays offline until Wi-Fi is turned on by hand. Restarting is safe.

## Back up first

Before changing system files, back up what you change, and if you can,
the whole storage. Some frames have no recovery mode to fall back on.
Disabling apps is safe to try: it can always be undone with `adb`.

## Security

These frames are not secure devices, and taking them over does not make
them more secure. Typical findings, on the Classic10 too:

- **Root `adb` over Wi-Fi without approval:** anyone on the network can
  connect on port 5555 and get root, with no prompt on the frame.
- **Root for every app:** `su` is built in, without an app that asks
  before granting it.
- **Old Android:** security patches from 2016, and test-signed firmware.
- **Web settings without a password**, when you turn them on in Sonos
  Display: anyone on the network can change settings and play music.

What helps:

- **Keep the frame on a trusted network**, or better a guest or IoT
  network that still reaches the speakers.
- **Disable the vendor's apps and updaters**, which also stops them
  talking to their cloud.
- **Turn off the web settings** when you do not use them.
- **Install nothing else** on the frame.
