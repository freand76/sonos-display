# Troubleshooting

[← Back to the README](../README.md)

| Problem | What to do |
|---|---|
| **No speakers found** | The frame must be on the same network as the speakers, and the network must pass multicast between them. Guest networks and some mesh or VLAN setups do not. Tap **Search again** in the settings. |
| **Warning sign top-right** | The frame has lost the speakers. It keeps searching, and the sign goes away once they answer again. |
| **Only My Sonos albums, no library** | The speakers need a music library set up in the Sonos app. Check **Settings → Albums → Sonos music library**. |
| **A Spotify link cannot be added** | The speakers know the Spotify account only once anything from Spotify has been played or added to My Sonos. Do that once in the Sonos app. |
| **Stuck on the Wi-Fi screen** | Tap the floating **Back to Sonos Display** button. If it is missing, run `make sideload-only` (it grants the overlay permission) and `make launch`. |
| **Brightness does not change** | During the off hours the backlight stays at its minimum. Check the off hours under **Settings → Display**. |
| **Your photos do not show** | Choose **Settings → Idle covers → Your images**, and put the photos in `Pictures/SonosDisplay`. The settings show how many photos the app finds. |
| **The update is not offered** | Updates are checked on the frame only, under **Settings → Updates**. The installer needs *Unknown sources* allowed in Android's security settings. |
| **A release does not install over your own build** | They are signed with different keys. Uninstall first with `make uninstall`, which also clears the settings. |
| **`adb` does not answer** | Check the frame's IP address. Restart the frame if needed; with the web settings on, `POST /api/reboot` restarts it too. |
| **The frame went offline after a Wi-Fi change over `adb`** | Turning Wi-Fi off over a Wi-Fi `adb` shell cuts the shell before Wi-Fi comes back on. Turn Wi-Fi on by hand on the frame. Restarting is always safe. |

## Logs

`make logcat` streams what the app sees: `PlaybackMonitor` for the
speakers, `IdleCovers` for covers and photos.
