# Drift for Huawei (fork of DriftWM for Android)

Based on [StepaandAlex69/DriftWM-for-Android](https://github.com/StepaandAlex69/DriftWM-for-Android) (V6 and later commits),
which is an Android port of [DriftWM](https://github.com/malbiruk/driftwm). GPL-3.0, see `LICENSE`.
All credit for the launcher itself goes to its authors. This fork adds the things below.

## What is added

- **Voice assistant, hands-free.** Opens a bottom sheet (by voice, the power button, the quick-settings tile or an optional microphone button on the home screen; the button's corner, size and distance from the edges are adjustable) with an
  animated orb, what was heard, the answer, tappable suggestions, a text field and the last exchanges. It is a
  conversation: after each answer it listens again until you say "stop" (or say nothing twice). Russian and English.
  Commands: open an app, back, home, app list, recent apps, previous/next app, notifications, quick settings, lock,
  screenshot, flashlight, volume, time, Wi-Fi, Bluetooth, settings, themes, hide/show labels and dots, repeat, stop.
- **Works without Google.** Speech recognition uses the phone's speech service when there is one; otherwise (or on
  request) the offline Vosk engine with a one-time model download (about 45 MB Russian / 40 MB English). Audio never
  leaves the phone. The only network use is that download (Drift asks first).
- **Call it like Google Assistant.** (1) Drift can be chosen as the phone's *default digital assistant*, so the power
  button / home long press opens it over any app. (2) Optional wake phrase (foreground service, offline, off by default;
  presets such as "привет помощник" / "hey assistant", or your own two-word phrase; "Test the wake phrase" shows what the
  phone hears). (3) A quick-settings tile. Settings > Voice assistant.
- **Protection from accidental wake-ups.** Strict mode (default): only the phrase standing alone, spoken quickly and clearly,
  counts; the detector stays silent while another app records (calls, voice messages, dictation); a wake-up that is
  followed by silence closes itself. Sensitivity can be changed, and "Test the wake phrase" shows the real decision.
- **More voice skills.** Timers and alarms (handed to the clock app), music keys (pause, play, next, previous), battery
  level, date, web search, routes, voice notes ("remember ...", "read my notes"), coin and dice.
- **Works on other phones too.** Maker-specific parts (autostart screens for Huawei, Xiaomi, OPPO/Realme/OnePlus, vivo,
  Samsung) are only used on those phones; everything else falls back to standard Android screens. 64-bit ARM phones,
  Android 11 or newer.
- **Previous / next app by voice or from the actions menu** (Drift keeps its own recent-apps order through the optional
  accessibility service). There is no gesture overlay: Drift does not touch the phone's own navigation gestures.
- **Extras** (Settings > Extras): saved looks ("profile night" by voice), a theme that follows day and night, your own
  spoken names for apps, an optional Waybar-style status bar, a terminal style for the assistant, and `neofetch`
  (system info in a terminal layout). These are look-and-feel touches; Drift does not run Linux inside the app.
- **Workspace fine-tuning** (Drift settings > Workspace fine-tuning): corner roundness, card opacity, border
  thickness, shadow, icon size, app names on/off, dot grid (on/off, size, brightness, spacing), darkening of a
  background picture, dock opacity. Live preview, one button resets it all. Only the look changes; layout and gestures
  (the Rust core) are untouched, and the defaults equal the original look.
- **System actions** (recent apps, notifications, quick settings, lock, screenshot) through the optional
  *Drift previews* accessibility service, for firmware (e.g. EMUI) whose own gestures may not work with a third-party home app.
- **Battery and autostart**: the actions menu ("More" in the assistant, or Settings) opens the maker's own screen for this phone.
- **One-file APK build** on GitHub (`.github/workflows/build-apk.yml`), result in *Releases*.

Palettes follow the well-known colour schemes the Omarchy themes are built on; they are not copies of Omarchy files.
See `КАК_СОБРАТЬ_APK.md` (Russian) for the step-by-step build instructions.

## Fixed signing key

Every build is signed with the key in `android/debug.keystore` (a public debug key, kept in the repository on purpose),
so a new build installs over the previous one and keeps its settings. This is a personal sideload build, not a store release.

## Links

- Official GitHub of this build: https://github.com/amigor812-bit/drift-huawei
- Original project: https://github.com/StepaandAlex69/DriftWM-for-Android
