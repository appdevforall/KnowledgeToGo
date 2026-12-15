# OTA update notes

Minimal, hand-curated notes shown in the in-app "update available" dialog.
One entry per published version, newest on top, just 1-3 editorial lines about the
main idea of the release — NOT a full changelog. The CI copies the topmost entry
verbatim into `update.json`; it never auto-generates it.

The full/official history lives in the GitHub Release notes (auto-generated on the
tag). This file is only the short summary end users read when they update.

Rule: the version header must match the release tag / `versionName` so the CI picks
the right entry.

## v1.3.0
Safer, clearer and better on older phones. New systems get their own random
passwords. You choose if the app sends usage data, or stays fully offline. One search
finds any Wikipedia or ZIM file, with a new Medicine category. Module installs show
their progress, and phone-to-phone copies say what failed and continue. Includes
fixes for older Android phones and a screensaver that protects the screen.

## v1.2.0
Faster, simpler and more private. Official systems and your own backups install
and restore in about half the time. One app now fits every phone: a single download
replaces the separate 32-bit and 64-bit versions. Each phone has its own identity,
copies do not carry personal records, and a new Privacy screen keeps outside
connections off unless you turn them on.

## v1.1.0
A maintenance update. Code on the Go gains its add-ons gallery and offline build
assets; Host code (Forgejo) now installs reliably; content updates and rebuilds
are more reliable. Recommended.

## v1.0.0
Knowledge to Go reaches 1.0 and leaves beta. This is the first stable release: the
reliability, setup, backup and restore, and phone-to-phone sharing from the beta
series, brought together and hardened. Thank you for testing along the way.

## v0.9.0-beta
Reliability and polish. Downloads no longer get stuck retrying; backup and restore show real progress
with a working Cancel; long operations keep running in the background and their notification takes you
straight back to the right screen; and the app looks and behaves more consistently throughout.

## v0.8.0-beta
K2Go now installs as a new app, so Android cannot update your current one into it. Start over
without losing anything: back up your library first (Settings > Backups & recovery), remove the old
app, install this release by hand, then restore your backup. Keeping both installed stops the new
app from starting.

## v0.7.0-beta
Welcome to Knowledge to Go. v0.7.0-beta brings a resilient install (pause/resume),
honest system state, and a refreshed Connect & Clone. Enjoy life offline.

## v0.6.0-beta
A complete redesign of the app and the setup experience — the biggest update since 0.5.
Setting up, backing up, restoring, and phone-to-phone sharing are now smoother and more reliable.
Installing this update is recommended.
