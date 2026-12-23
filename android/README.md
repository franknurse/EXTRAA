# Duty Tracker - Native Android App (Kotlin)

Native Android version of the Duty Tracker web app, for building in Android Studio.

## Features

- Calendar tracker for Extra / Night / On-Call duties (tap to toggle, long-press for the day editor with notes)
- Per-month rates with automatic earnings calculation
- Monthly Summary (select any month), All Months, and Yearly Summary tables
- Payment status per month (PAID / PENDING toggle)
- Undo (last 20 changes)
- Backup export / import as JSON (compatible with the PWA backup format)
- Share report via Android share sheet

## Build in Android Studio

1. Open Android Studio → **File → Open** → select this folder (`DutyTracker`).
2. If prompted about the Gradle wrapper, accept to create/download it (Gradle 8.7, AGP 8.5.2, Kotlin 1.9.24).
3. Let Gradle sync finish.
4. Run on an emulator or your phone (enable USB debugging first).

## Build an installable APK

**Debug APK (quick, for personal use):**
- Menu: **Build → Build Bundle(s) / APK(s) → Build APK(s)**
- The APK appears in `app/build/outputs/apk/debug/app-debug.apk`.

**Signed release APK (for sharing):**
1. **Build → Generate Signed Bundle / APK → APK**
2. Create a keystore (keep it and its passwords safe - you need the same one for all future updates).
3. Choose **release**, finish. APK is in `app/release/`.

## Data format

Same JSON structure as the web app (`extra`/`night`/`call` day arrays, `rates`, `paid`, `notes`), stored in SharedPreferences. Backup files are interchangeable with the PWA.
