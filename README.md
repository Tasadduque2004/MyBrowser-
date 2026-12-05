# Tasadduque's Browser

A custom privacy-focused Android browser built with Kotlin and Android WebView, featuring permanent cloud-synced history, multi-tab browsing, camera/file uploads, and automated APK builds via GitHub Actions.

## Key Features

- No Incognito / Private Mode: Completely transparent browsing with zero private tabs.
- Permanent History (Local + Cloud Sync): Every visited page and search query is automatically saved with date & time in local SQLite and synced via Firebase Firestore (no delete option).
- Email Account Sync: Sign in with your Email & Password to access your saved history across any Android device.
- Clean Light Mode & Dark Mode: Opens in Light Mode by default with an instant Dark Mode toggle in Quick Controls.
- Smart Search Bar: Live Google Search autocomplete suggestions, recent history dropdown, and visible search query display.
- Built-in Start Page & Multi-Tabs: Quick shortcut tiles on the home screen and a card-based tab switcher.
- Quick Controls Menu: Desktop Site Mode (1280px layout), Find in Page, Text Zoom (70% - 160%), Copy Link, and Share.
- Full Upload, Camera & Download Support: Upload photos/videos/PDFs via Gallery or direct Camera capture, WebRTC live camera permission prompt, fullscreen video playback, and downloads (normal, blob, and data URLs).
- App Link Integration: Supports opening external http/https links from WhatsApp and other apps, plus opening whatsapp://, upi://, tel:, mailto:, and intent:// links.

## Security & Privacy

- HTTPS-only browsing (cleartext HTTP disabled, mixed content blocked).
- Third-party tracking cookies blocked.
- Google Safe Browsing enabled (Android 8.0+), local file access disabled, geolocation disabled, and app backup disabled.
- Firebase Firestore security rules restrict cloud history access strictly to the signed-in user's UID.

## Tech Stack

- Kotlin (2.4.21), Android Views & WebView, AndroidX WebKit
- SQLite (SQLiteOpenHelper)
- Firebase Authentication & Cloud Firestore (BoM 35.2.0)
- GitHub Actions CI/CD (gradle assembleDebug)

## How to Get the APK

1. Open the Actions tab in this GitHub repository.
2. Click the latest green Build Android APK workflow run.
3. Download MyBrowser-APK from the Artifacts section, extract the zip, and install app-debug.apk (Android 7.0+).

Note: If you clone or fork this project, add your own app/google-services.json from Firebase Console with Email/Password Auth and Firestore enabled.
