# TubeShield

A lightweight Android (Kotlin + Material 3) YouTube client wrapper with multi-layer ad blocking and SponsorBlock integration.

- **Official Download Page:** https://vraativ.github.io/vraativ-TubeShield/
- **Latest Signed APK (always newest):** https://github.com/vraativ/vraativ-TubeShield/releases/latest
- **Search keyword:** `vraativ tubeshield`

## Features

- **Network Request Blocking (`AdBlockEngine`)**
  - Intercepts WebView requests via `shouldInterceptRequest` and returns an instant `204 No Content` response for known ad/tracking domains (`doubleclick.net`, `googlesyndication.com`, `googleadservices.com`, localized `adservice.google.*`, `ads.youtube.com`, `imasdk.googleapis.com`, etc.).
  - Filters first-party YouTube ad endpoints (`/pagead/`, `/api/stats/ads`, `/get_midroll_info`, `/youtubei/v1/player/ad_break`, `/ptracking`) and ad-tagged `googlevideo.com` streams (`adformat=`) without breaking regular video playback.
- **Cosmetic CSS & Banner Hiding (`adblock_styles.css`)**
  - Hides promoted feed cards, companion banners, player overlays, and upsell dialogs on both `m.youtube.com` and `www.youtube.com`.
- **Deep Player JSON Ad Stripping (`adblock_script.js`)**
  - Optional interceptor for `/youtubei/v1/player` responses and `ytInitialPlayerResponse` that strips `adPlacements`, `playerAds`, `adSlots`, and `adBreakHeartbeatParams`.
- **Auto-Skip Video Ads (`adblock_script.js`)**
  - Watches playback via `MutationObserver` + interval check, auto-clicks Skip buttons, mutes, speeds up, and seeks to the end of unskippable ads—then restores your original mute state and playback speed.
- **SponsorBlock Integration (`SponsorBlockClient`)**
  - Uses the official SHA-256 hash-prefix privacy endpoint (`https://sponsor.ajay.app/api/skipSegments/<4-char-prefix>`) so the full video ID is never sent.
  - Caches segments in memory and supports selectable categories (Sponsor, Self-Promo, Interaction, Intro, Outro, Preview, Filler).
  - Auto-skips segments with a floating **Undo** toast pill.
- **Stats & Controls Dashboard (`DashboardBottomSheet`)**
  - Dark Material 3 bottom sheet displaying session and all-time stats (Ads Blocked, Video Ads Skipped, Sponsors Skipped, Time Saved), master protection toggle, per-feature switches, SponsorBlock category chips, recent blocked activity log, and quick actions (Reload, Clear Cache, Reset Stats).
- **Background Audio Playback (`BackgroundAudioService`)**
  - Keeps WebView audio playing when minimized or screen-locked using a `mediaPlayback` foreground service, partial wake lock, and Page Visibility API spoofing.
  - Shows a persistent notification with video title and **Play / Pause / Stop** controls (falls back to Picture-in-Picture when disabled).
- **Hide YouTube Shorts (`hide_shorts_styles.css`)**
  - Live dashboard toggle to hide Shorts shelves, feed cards, and the Shorts bottom tab on mobile and desktop YouTube.
- **Shorts Quality Control (`ShortsQualityHelper`)**
  - Floating top-right quality pill shown on `/shorts/` pages plus a default **Shorts Quality** selector in the Dashboard (`Auto`, `1080p`, `720p`, `480p`, `360p`, `240p`, `144p`) that auto-applies as you swipe between Shorts.
- **Download to Gallery (`GalleryDownloader`)**
  - Top-bar download button that captures available progressive MP4/WebM streams from player responses, offers a quality picker, and saves directly into the phone Gallery (`Movies/TubeShield`) via `MediaStore` (Android 10+) or `MediaScanner` (Android 7–9) with progress and tap-to-open notifications.
  - For videos using encrypted or split adaptive-only streams, displays a Share / Copy Link dialog instead of failing silently.
- **Video Experience**
  - **Light mode by default** with a live **Light / Dark** toggle in the Dashboard (syncs both native UI and YouTube theme), fullscreen landscape playback with immersive system bars, **edge-to-edge display cutout support**, **2-finger pinch-to-zoom (Fit / Fill / up to 3× + pan)** that keeps player controls unclipped, Picture-in-Picture (Android 8.0+), and YouTube deep-link handling.

## Build & Test

Prerequisites: Android SDK (`compileSdk 35`, `build-tools 35.0.0`), JDK 17+, and Gradle 8.8+.

```bash
# Run unit tests
gradle testDebugUnitTest

# Build debug APK
gradle assembleDebug
```

The debug APK is generated at:
`app/build/outputs/apk/debug/app-debug.apk`

Install on a connected device via ADB:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
