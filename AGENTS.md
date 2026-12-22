# Notes for agents

Sonos Display: a Kotlin Android app that turns a cheap photo frame into a
Sonos now-playing display. See README.md, and docs/ for features, setup
and building.

## Constraints

- Must run on Android 6.0.1 (minSdk 23, targetSdk 30) on a slow Allwinner
  A33 at 1280×800. Check that any new API or library works on API 23.
- The app is the frame's HOME launcher: Android restarts it right after a
  force-stop. The frame has no Back or Home key.
- Sonos is reached locally only: UPnP/SOAP on port 1400, via the group
  coordinator. Only joining or leaving a group and a single room's volume
  go to that room's own speaker. No cloud, accounts or extra server.
- Android 6 lacks newer root certificates; HTTPS to modern hosts may fail.

## Build, test, release

- `make check`: unit tests and lint, as CI runs them. `make test` for tests
  only. Every target that installs the app runs the tests first.
- Release builds are signed via `SIGNING_*` environment variables; without
  them the APK is unsigned. Never commit a keystore or password.
- Release: push an annotated tag `vX.Y.Z` (`git tag -a`) on `main`; CI
  tests, builds, signs and publishes it. Version codes come from the CI
  run number.
- Pure logic goes in testable objects (`AlbumShelf`, `QueueAlbum`,
  `SonosApi` parsers) with tests in `app/src/test`.

## Testing on a real frame and speakers

- Test every screen change in both landscape and portrait: portrait has its
  own layouts (`res/layout-port`), and 1.5.0 crashed there at every start.
  Set the orientation back afterwards.
- Before test playback, read the speaker's state (source, queue, position,
  volume, play mode), set the volume to 0 on every speaker in the group,
  and restore exactly that state afterwards. If music is playing, leave it
  alone and test only the screens.
- Before grouping tests, note which rooms are grouped and which leads,
  and restore the groups afterwards.
- Run adb commands that may drop the network detached on the device.
- Screenshots for the README use made-up room and network names.

## Repository

- `tools/`, `covers/` and `device-backup/` are git-ignored on purpose:
  never commit them.
- Commit titles at most 50 characters, bodies wrapped at 70, saying why
  rather than how.
