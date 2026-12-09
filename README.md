# JJ Tracker (Android)

A personal gym tracker: log sets by weight, reps and effort (1–3), start workouts from saved routines, and see progress and personal bests.

- Works fully offline. The app has no internet permission; workouts are saved on the phone only.
- Uninstalling the app or clearing its storage deletes your workouts.

## Getting the app

Every push to `main` builds the app on GitHub. Open the repository's **Releases** page on your phone, download `JJ-Tracker.apk` from the newest release, and open it to install. Android will ask you to allow installs from your browser the first time.

New builds use the same signing key (`app/jj-tracker.keystore`), so installing a newer `JJ-Tracker.apk` updates the app and keeps your workouts.

## Changing the app

The whole interface is `app/src/main/assets/index.html`.
