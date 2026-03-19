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
- Direct file links are downloaded to the device using Android `DownloadManager` (saved in the system `Downloads` folder).
- `INTERNET` is required; on Android < 10, the app may request `WRITE_EXTERNAL_STORAGE` to complete downloads.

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

## CI/CD (GitHub Actions)
This repo includes a GitHub Actions workflow that automatically builds a **debug APK** on code changes.

- Workflow file: `.github/workflows/android-debug-apk.yml`
- Runs on:
  - `push` to `main` or `master`
  - `workflow_dispatch` (manual)
  - `pull_request` (builds and uploads artifacts; it skips creating a GitHub Release)
- What it builds: `./gradlew assembleDebug` (no signing secrets needed for debug builds)
- Outputs:
  - GitHub Actions artifact: `app-debug-apk`
  - GitHub Release upload (on non-PR events): APK asset(s) created with a tag like `debug-apk-<run_id>-<attempt>`

To install on your device without ADB:

- Open the repo’s **Releases** page and download the latest debug APK from the workflow-created release.
- Or open a specific **Actions** run and download the `app-debug-apk` artifact.
- Then tap the APK on your phone to install (you may need to allow “install unknown apps” for your downloader).

## Project structure

- App code lives in `app/`
- The core logic is in `app/src/main/java/com/masrooraijaz/dumbbrowser/MainActivity.kt`
- UI layout is in `app/src/main/res/layout/activity_main.xml`

