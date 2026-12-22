# Building

[← Back to the README](../README.md)

## What you need

- `make`, `adb`, and a JDK 17 or newer to start Gradle. Gradle downloads
  the JDK 25 toolchain it builds with by itself.
- The Android SDK with **platform 30** (Android 11) and build tools, from
  Android Studio's SDK Manager or the command-line tools.
- The SDK's location, in `local.properties` in the repository root
  (Android Studio creates it), or in `ANDROID_HOME`:

  ```properties
  sdk.dir=/path/to/Android/Sdk
  ```

The Makefile uses `$HOME/Android/Sdk/platform-tools/adb`. Override it
with `make ... SDK_ROOT=/path/to/Android/Sdk` or `ADB_BIN=adb`.

## Build and test

```bash
make build      # debug APK: app/build/outputs/apk/debug/app-debug.apk
make test       # unit tests
make check      # unit tests and lint, as GitHub runs them
make release    # tests, then the release APK
```

The targets that install the app (`sideload`, `run`, `frame-run`,
`frame-release`) run the unit tests first and stop if one fails.

## Signing

A release build is signed when these environment variables are set, and
unsigned otherwise:

| Variable | |
|---|---|
| `SIGNING_KEYSTORE` | The keystore file |
| `SIGNING_STORE_PASSWORD` | Its password |
| `SIGNING_KEY_ALIAS` | The key's alias |
| `SIGNING_KEY_PASSWORD` | The key's password |

Never commit a keystore or a password.

Your own signed build cannot update a release from GitHub, and the other
way round: Android only installs updates signed with the same key.

## Make targets

| Target | What it does |
|---|---|
| `test`, `check` | Run the unit tests; `check` adds lint |
| `build` | Build the debug APK |
| `release` | Test, then build the release APK (signed when `SIGNING_*` is set) |
| `run` | Test, build, install and start on `SERIAL` |
| `frame-connect`, `frame-disconnect` | `adb connect` / `disconnect` to `FRAME_IP:5555` |
| `frame-run` | Connect, test, build, install and start on the frame |
| `frame-release` | Test, build and install the release APK on the frame |
| `frame-home`, `frame-restore` | Make the app the home screen / bring back the stock app |
| `push-covers` | Copy photos from `COVERS` (default `./covers`) to the frame |
| `logcat` | Stream the app's log |
| `screenshot` | Save the screen to `screenshot.png` |
| `uninstall` | Remove the app |
| `emulator`, `wait`, `avds`, ... | Android emulator helpers (`AVD=<name>`) |

Run `make` for the full list.

## Testing on a frame

- Unit tests cover the logic that needs no device: the Sonos parsers,
  album order, queue albums and similar. They live in `app/src/test`.
- Everything else is tested on a real frame and real speakers. The
  emulator and Waydroid cannot find Sonos speakers: their network does
  not pass the multicast the app searches with.
- Before test playback, note the speakers' state and set the volume to 0,
  and put it all back afterwards. Before testing the rooms panel, note
  the groups too.

## Releases

Every push runs the unit tests and lint on GitHub Actions
(`.github/workflows/build.yml`), then builds a signed release APK.
Nothing is built when a test or lint fails. Builds of every commit on
`main` are under the repository's
[Actions](https://github.com/freand76/sonos-display/actions) tab.

To publish a release, push an annotated tag `vX.Y.Z` on `main`, with a
message saying what the release brings:

```bash
git tag -a v1.5.0 -m "Group rooms and set their volume from the frame"
git push origin v1.5.0
```

GitHub then publishes the release with its APK, and frames find it under
**Settings → Updates**. Version codes come from the build's run number,
so each release is newer than the last.

The signing key lives in the repository secrets `KEYSTORE_BASE64`,
`SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`.
Without them the release APK is unsigned.
