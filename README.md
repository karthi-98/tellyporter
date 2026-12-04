# TellyPorter

Mirror your iPhone or iPad onto an Android TV, using the **Screen Mirroring** button that's
already in Control Center. Nothing to install on the phone.

TellyPorter turns the TV into an AirPlay-compatible receiver. It's free, open source (GPL-3.0),
and has no ads, accounts, analytics or tracking. Everything stays on your home network.

> TellyPorter is an independent project. It is not affiliated with, endorsed by or sponsored by
> Apple Inc. AirPlay, iPhone and iPad are trademarks of Apple Inc.

## Status

Early, version 0.1. An earlier build mirrored an iPhone's screen at 1080p on one TV (Android 11,
32-bit ARM). The current code (OpenSSL 3.5, 64-bit support) has **not yet been re-tested on a TV**,
and audio, long sessions, rotation, other TV brands and 64-bit TVs are still unchecked.
Reports from other TVs are very welcome (see [Reporting a problem](#reporting-a-problem)).

**Features:** full-screen mirroring, an optional PIN, choosing the name shown on the iPhone,
720p/1080p and 30/60 fps, starting when the TV turns on, and an on-screen diagnostics page.

**Not supported:** sending videos from apps to the TV as a stream (only full-screen mirroring),
and DRM-protected video, which apps like Netflix block from being mirrored.

## Requirements

- An Android TV or Google TV running **Android 8.0 or newer**, on an ARM chip (almost all TVs).
- The iPhone/iPad and the TV on the **same Wi-Fi network**. Some routers block devices from
  seeing each other ("AP isolation" or "client isolation"); turn that off if the TV doesn't appear.

## Install

There is no downloadable release yet. Until the first one appears under
[Releases](https://github.com/karthi-98/tellyporter/releases), [build the APK from source](#build-from-source).
Then install it on the TV in one of these ways:

- **USB stick:** copy the APK onto a USB stick and plug it into the TV. Open it with a file manager
  on the TV, and allow "Install unknown apps" for that file manager when asked.
- **adb:** with developer options and USB/network debugging on, run `adb install -r app-release.apk`.

**Optional, recommended:** let TellyPorter come to the front by itself when an iPhone connects.
Android TV has no settings screen for this, so grant it once over adb:

```sh
adb shell appops set com.laddder.tellyporter SYSTEM_ALERT_WINDOW allow
```

Without it, open TellyPorter yourself before you start mirroring.

## Use

1. Open **TellyPorter** on the TV once. Pressing Back hides it, but it stays ready in the background.
2. On the iPhone, open Control Center, tap **Screen Mirroring**, and choose the TV.
3. To stop, tap **Stop Mirroring** on the iPhone.

**Security note:** by default any device on your Wi-Fi can mirror to the TV. On a shared network,
turn on **Settings → Require PIN**, so a code shown on the TV must be entered on the iPhone.

## Reporting a problem

Open **Settings → Diagnostics** on the TV, take a photo of the screen, and attach it to a
[new issue](https://github.com/karthi-98/tellyporter/issues/new/choose) together with the TV model and the iOS version.

## Build from source

You need Android Studio (or JDK 17+ and the Android SDK) with **NDK 28.2.13676358** and
**CMake 3.22.1**, plus `bash`, `perl` and `curl` (on Windows, Git Bash is enough).

```sh
git clone --recurse-submodules https://github.com/karthi-98/tellyporter.git
cd tellyporter
bash scripts/build-openssl.sh       # once: builds OpenSSL 3.5 for the TV's CPU types (~5 minutes)
./gradlew :app:assembleRelease      # Windows: .\gradlew.bat :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. If you cloned without
`--recurse-submodules`, run `git submodule update --init` first.

Release builds are signed with your debug key unless you provide a release key, either in
`keystore.properties` (copy `keystore.properties.example`) or through the `TELLYPORTER_KEYSTORE`,
`TELLYPORTER_KEYSTORE_PASSWORD`, `TELLYPORTER_KEY_ALIAS` and `TELLYPORTER_KEY_PASSWORD` environment variables.

### Project layout

- `app/src/main/java/com/laddder/tellyporter/`: receiver controller, foreground service, settings, Compose UI for TV
- `app/src/main/cpp/`: JNI bridge (`airplay_jni.c`), MediaCodec video decoder, AAudio audio player, NsdManager-based service announcements
- `third_party/`: UxPlay and libplist (git submodules), and the OpenSSL build output (see [third_party/VERSIONS.md](third_party/VERSIONS.md))
- `scripts/build-openssl.sh`: downloads, verifies and builds OpenSSL

## Contributing

Bug reports, TV compatibility reports and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits and licence

TellyPorter is licensed under the **GNU General Public License v3.0 or later**; see [LICENSE](LICENSE).
You may use, share and change it, and if you distribute a changed version you must share its source
under the same licence.

It is built on the work of others:

- [UxPlay](https://github.com/FDH2/UxPlay) (GPL-3.0), and the projects it grew from: RPiPlay, shairplay and playfair
- [libplist](https://github.com/libimobiledevice/libplist) (LGPL-2.1)
- [llhttp](https://github.com/nodejs/llhttp) (MIT)
- [OpenSSL](https://www.openssl.org) (Apache-2.0)
- AndroidX and Jetpack Compose (Apache-2.0)

The full licence texts are in the app under **Settings → About and licences**.
