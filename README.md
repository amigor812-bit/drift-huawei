# DriftWM for Android

An Android port of [DriftWM](https://github.com/malbiruk/driftwm), bringing its window management experience to Android devices

## About

DriftWM for Android is a community-developed fork of the original DriftWM project, adapted to work on Android

The goal of this project is to bring the original project's features and design to Android while maintaining its core philosophy

## Features

- Android-compatible implementation
- Adapted from the original DriftWM project
- Tested on multiple real Android devices

## Requirements

- **Minimum:** Android 11 (API 30)
- **Recommended:** Android 16 (API 36)
- **Target SDK:** 36

Android 11 and newer are supported, but Android 16 is recommended for the best experience

## Installation and Setup

### Step 1: Install DriftWM and set it as the default launcher

1. Download the latest APK from the [Releases](../../releases/latest) page
2. Open the downloaded APK on your Android device
3. Allow installation from this source if Android asks for permission
4. Follow the on-screen instructions to install the application
5. Open your phone's **Settings** and find **Default apps** (the exact name may vary by device)
6. Open the **Home app** or **Default launcher** setting and select **Drift**

If you cannot find the setting, use the search bar in your phone's Settings and search for **Default apps** or **Home app**

### Step 2: Enable Drift Preview for thumbnails

1. Open your phone's **Settings**
2. Find **Accessibility**
3. Open the list of accessibility services and enable **Drift Preview**

The exact menu names may vary depending on your device

**Note:** Drift Preview is only required for thumbnails. Enable it if you want to use the thumbnail feature; it is not required for the launcher itself

## Huawei (EMUI) notes and voice assistant

- **Mic button** (top right): tap = voice command (Russian/English), long press = system actions menu
  (recent apps, notifications, quick settings, lock, screenshot, battery/autostart, diagnostics).
- Voice commands: "open <app>", back, home, recent apps, notifications, quick settings, flashlight,
  louder/quieter, screenshot, lock, what time is it, Wi-Fi, Bluetooth, settings.
- Recents/notifications/lock/screenshot go through the optional **Drift previews** accessibility service
  (`performGlobalAction`). EMUI's own system gestures may not work with a third-party home app; this is
  the fallback. Enable the service in Settings > Accessibility.
- Speech recognition uses the phone's recognition service; if there is none (no Google services) the
  system voice-input dialog is used, and if that is missing too the app says so.
- On EMUI allow Drift to run in the background: long press the mic > "Battery / autostart (Huawei)".
- CI: `.github/workflows/build-apk.yml` builds `app-debug.apk` (Actions > Build APK > Artifacts).

## Download

Get the latest version from [GitHub Releases](../../releases/latest)

## Device Testing

DriftWM for Android has been tested on multiple real Android devices. Compatibility and functionality may still vary depending on the Android version and device

## Security Notice

Drift is intended to be safe to use. However, your device's built-in security scanner or antivirus may occasionally display a warning during installation. This may be a false positive

Only install the APK downloaded from this project's official [GitHub Releases](../../releases/latest) page. If a security warning appears, verify that the APK came from the official release before deciding how to proceed

## Original Project

This project is based on [DriftWM](https://github.com/malbiruk/driftwm), created by its original developers

All credit for the original project goes to its respective authors

## Disclaimer

This is an independent community fork and is not an official release of the original DriftWM project

Compatibility and functionality may vary depending on the Android version and device

## License

Please refer to the [LICENSE](LICENSE) file for licensing terms
