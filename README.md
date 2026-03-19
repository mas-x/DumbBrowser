# DumbBrowser (vibe-coded)

A minimal, distraction-free Android browser built with Kotlin + `WebView`.

This is a *vibe-coded* project: it focuses on one job (browsing) by keeping only a single address bar and the WebView, while blocking common social sites to reduce distractions.

## What it does

- **One address bar only** (no tabs, no extras).
- **Auto-prepends `https://`** when you type a domain without a scheme.
- **Normal page navigation** for `http` / `https` URLs (including redirects and in-page links).
- **Strict social blocking** using `WebViewClient` navigation interception + hostname matching (`endsWith` semantics).
- **Blocked sites show a simple message** instead of loading the page: `This site is blocked 🚫`.
- **Back button behavior**:
  - goes back in the `WebView` history when possible
  - otherwise exits the app

## Blocked domains (and subdomains)

The app blocks these hostnames (including subdomains):

- `instagram.com`
- `facebook.com`
- `fb.com`
- `reddit.com`
- `x.com`
- `twitter.com`
- `tiktok.com`
- `snapchat.com`

## Distraction prevention details

- Only `http` / `https` navigation is allowed. Other schemes (like `mailto:` / `tel:`) are ignored to avoid external app launches.
- File access is disabled in `WebView`:
  - `allowFileAccess = false`
  - `allowContentAccess = false`
  - file chooser is blocked (`onShowFileChooser` returns without returning files)
- `INTERNET` permission is the only permission declared.

## Build & run

Prerequisites:

- Android Studio
- Android SDK installed (the project targets API 36)
- A device/emulator running Android API 24+

From the project root:

```bash
./gradlew :app:assembleDebug
```

Then run the app from Android Studio.

## Project structure

- App code lives in `app/`
- The core logic is in `app/src/main/java/com/masrooraijaz/dumbbrowser/MainActivity.kt`
- UI layout is in `app/src/main/res/layout/activity_main.xml`

