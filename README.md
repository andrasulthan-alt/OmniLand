# OmniLand

A Dynamic Island–style overlay for Android. OmniLand puts a small pill around your front camera that expands to show music controls, notifications and charging status.

OmniLand is a fork of [NothingLand](https://github.com/TheSerphh/NothingLand), originally made for Nothing phones. This fork focuses on making it work well on **any Android phone**, with signed releases you can update without reinstalling.

## Features

- **Calls**: incoming calls with Answer / Decline buttons, and a live timer during a call
- **Timers and stopwatches**: a live countdown or stopwatch from your Clock app
- **Downloads and uploads**: live progress from any app that shows a progress notification
- **Media**: current song, playback controls and an audio visualizer
- **Notifications**: incoming notifications in the island; choose which apps are allowed
- **Charging**: battery level while the phone is charging
- **Gestures**: tap, long-press and swipe to expand, collapse or dismiss
- **Looks**: custom background color, accent color or your own background image; adjustable size and position
- **Automatic positioning**: the island centers itself on your front camera (Android 11+)
- **Two activities at once**: when two things are active (for example music and a timer), the second one appears as a small bubble next to the island; tap it to swap
- **Album colors**: the island takes on a color from the album art of the song that's playing
- **Smooth animations and haptic feedback**
- **Maps navigation**: next turn, distance and ETA from Google Maps and other navigation apps
- **Hotspot status**: connected devices while your hotspot is on
- **Gestures on the idle island**: tap, double tap, long press and swipes can toggle the flashlight, open the camera or an app, take a screenshot, open notifications or quick settings, and more
- **Quick cards**: a sliders card (brightness, media volume, flashlight brightness) and a favorite apps card
- **Mini system events**: Bluetooth connected, ringer mode, airplane mode, hotspot, headphones, low battery, battery saver
- **Charging estimate**: time until full while charging
- **Demo mode**: fake call, timer, download and navigation events to try everything out

Most of these can be switched off individually in OmniLand's settings.

## Requirements

- Android 8.0 or newer
- Background blur needs Android 12 or newer (the island works without it on older versions)

Tested on a Samsung Galaxy S20 Ultra running Pixel Experience (Android 13). Each release is also checked on Android 12, 13, 14, 15 and 16 emulators, including a 16 KB page-size device.

Calls and timers are recognised from the phone and clock apps of Google (Pixel, Nothing, Motorola and Pixel-based ROMs), Samsung, Xiaomi / Redmi / POCO, OPPO / realme / OnePlus, vivo / iQOO, Huawei, Honor, Infinix / Tecno / itel, ASUS, Sony, LG, Lenovo, ZTE and AOSP or LineageOS builds, and from other clock apps such as Fossify Clock. Reports from other phones are welcome in [Issues](https://github.com/andrasulthan-alt/OmniLand/issues).

## Download

- **GitHub Releases**: [latest APK](https://github.com/andrasulthan-alt/OmniLand/releases/latest)
- **Obtainium** or **Komi Store**: add `https://github.com/andrasulthan-alt/OmniLand`

Updates install over the previous version and keep your settings.

> **Upgrading from 0.4 or earlier?** Version 0.5 has a new app ID, so uninstall the old OmniLand once before installing 0.5. This is only needed once.

## Setup

1. **Install the APK.** Google Play Protect may block it, because the app uses accessibility and notification access. If so, open Play Store > profile > Play Protect > settings, turn off "Scan apps with Play Protect", install OmniLand, then turn scanning back on.
2. **Open OmniLand** and grant the permissions it asks for.
3. **Turn on the accessibility service**: Settings > Accessibility > Installed apps > OmniLand.
   On Android 13 and newer you'll first see **"Restricted setting"**. Tap OK, then go to Settings > Apps > OmniLand, tap **Allow restricted settings** (in the ⋮ menu or at the top right), and try again.
4. Optional: in OmniLand, tap **Disable battery optimization** so the system doesn't stop the island in the background.
   On Xiaomi, OPPO, realme, OnePlus, vivo, Huawei, Honor, Infinix, Tecno, itel, ASUS and Samsung phones there is also **Let OmniLand run in the background**, which opens the phone's own autostart or background screen. Allow OmniLand there, or the phone may stop the island after a while.

> **After updating OmniLand**, if calls, timers or notifications stop appearing in the island, restart your phone once. Android sometimes doesn't reconnect notification access after an app update.

## Permissions

| Permission | Why |
|---|---|
| Accessibility service | Draws the island over other apps and the status bar |
| Notification access | Shows notifications and detects media playback |
| Microphone (record audio) | Only for the music visualizer; audio is analyzed live and never recorded or saved |
| Photos / storage | Only if you choose a custom background image |
| Internet | Only to check GitHub for a newer OmniLand version |
| Query installed apps | To list apps in the notification filter, gestures and the favorite apps card |
| Modify system settings | Only if you use the brightness slider; asked for when you first move it |
| Nearby devices (Bluetooth) | Only to show "headphones connected" events |

OmniLand has no ads, no analytics and no tracking.

## How it's built

Since 1.0, OmniLand is split in two:

- **`rust/core`**: the island's decisions, written in Rust. Which notifications show, call and timer detection, call buttons, the activity queue, gestures, position and size, colours, media progress, battery and Bluetooth events, settings and the update check. It has no Android code, so every rule is covered by plain `cargo test`.
- **`app/`**: a thin Java layer that reads what Android reports, asks the core what to do (`core/Native.java`, JSON over JNI) and draws the island.

To build locally you need Rust, the Android NDK and [cargo-ndk](https://github.com/bbqsrc/cargo-ndk):

```
cd rust
cargo test
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -P 26 -o ../app/src/main/jniLibs build --release -p omniland-android
cd ..
./gradlew assembleDebug
```

Gradle stops with a clear message if the Rust library hasn't been built.

Every push to the `NL-beta` branch runs two GitHub Actions workflows:

- **Build APK**: Rust checks and tests, the Rust core for arm64, 32-bit ARM and x86_64, then the APK (Actions tab > Build APK > Artifacts). Release builds are signed with the project's release key, stored as repository secrets. Forks without those secrets get a debug APK instead.
- **Device test**: installs the app on Android 12 to 16 emulators (plus one with 16 KB memory pages), turns on its services and checks notifications, calls, timers, downloads, gestures, rotation, the lock screen and every settings screen. It then checks the island with other apps: a real incoming call and a real Clock timer from the emulator's own apps, and small stand-in apps (in `testapps/`) that use the package names of Spotify, Deezer, WhatsApp, Telegram, Samsung Clock, the Samsung Phone app, Xiaomi's Phone app and the OPPO and vivo Clock apps. The flashlight gesture, wired headphones and Bluetooth are checked as well. Screenshots are kept as artifacts.

## Credits and license

- Original app: [NothingLand](https://github.com/TheSerphh/NothingLand) by theglitchh, released under the MIT License. The original notice is kept in [LICENSE-NothingLand-MIT.txt](LICENSE-NothingLand-MIT.txt).
- Navigation parsing, hotspot detection and system-event handling follow the approach of [Smart Island](https://github.com/agupta07505/SmartIsland) by Animesh Gupta (GPL-3.0), re-implemented for OmniLand. Ideas for notification filtering, call buttons and clock parsing also come from Smart Island, [Expressive Cutout](https://github.com/EvanKoe/expressive-cutout) (GPL-3.0) and [islet](https://github.com/dylanneve1/islet) (Apache-2.0).
- OmniLand, including all changes in this fork, is licensed under the [GNU General Public License v3.0](LICENSE).
