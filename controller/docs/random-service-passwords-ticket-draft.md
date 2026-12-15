# Jira ticket - per-box random service passwords

CREATED as K2GO-649 on 2026-12-14 (the maintainer's direct OK, HARD-2). COL-3 search ran and was
clean (no duplicate; related: K2GO-552, K2GO-512). Labels `ui` and `strings` set. Assignee and
reporter: the maintainer. No Epic. Relates links added to K2GO-552 and K2GO-512. This file is the
draft the created ticket was built from.

- Project: K2GO. No Epic (Epic K2GO-3 is closed; new work has no Epic).
- Type: Story (functional change to the APK and the box).
- Labels: `ui`, `strings` (COL-3: the work changes user-facing UI and strings).
- Assignee: the maintainer.
- Links: Relates to K2GO-552 (the password-change machinery this builds on). Reverses the UI part
  of ADFA-5044 (no custom password shown). Relates to K2GO-592 / K2GO-552 (the account seed,
  K2G-11).

- Search line to run before creation (COL-3):
  `project = K2GO AND text ~ "password random admin service" AND (statusCategory != Done OR resolved >= -90d)`
  Record the result as: "Search: <JQL>; duplicates: <none|KEY>; related: K2GO-552, ADFA-5044".

---

## Title

K2GO-XXXX feat(auth): random per-box service passwords, viewable when in sync

## Current behavior

Each box service (Kolibri, Calibre-Web, Forgejo) ships with a published default admin password that
is the same on every box and is documented in public. The app shows a start-up reminder when a
service still takes that default, and the user must open Settings > Authentication and change each
password by hand. The app never shows a service password.

## Desired behavior

- Each box gets a strong random admin password per service instead of the published default. On a
  fresh box this happens at provisioning, followed by an acknowledge-only dialog that tells the user
  the box is protected with a different random password per service, and where to view, change or
  reset them (Settings > Authentication).
- Settings > Authentication, per service: view the password, copy it, "Randomize again", and
  "Reset to factory default".
- A password (app-generated) is shown only after the box confirms it is in sync (it signs in). The
  app never shows a password that is not in sync. A manual, user-typed password is never shown.
- The existing start-up reminder stays for the cases provisioning does not cover (older box, after a
  reset to factory, a service added later). It gains a one-tap "Resolve" that randomizes every
  affected service at once and shows the new values, and keeps the existing dismiss ("not now, do
  not show again").
- "Reset to factory default" stays available for version 1, with a clear warning that it puts the
  public password back and the reminder returns.

## Why the user wants this

- A box that runs on a world-known password is a real risk in the field. A random password per box
  removes that risk without asking a non-technical user to invent and remember a password for each
  service.
- If a password leaks (someone copied it), the user has a cheap answer: tap "Randomize again", copy
  the new value, and the old copy is dead.
- The user can view the real password, so they can sign in to a service directly when they need to.

## Scope

- Box (dash-node): a `randomizePassword(service)` that reuses the existing set-save-verify path and
  the per-service lock; a strong generator that passes the existing password rule for every service,
  Forgejo's minimum included; a reveal that returns the value only when the live state is in sync and
  the entry is app-generated; a provenance mark on app-generated entries in `credentials.json`; the
  REST routes for randomize and reveal; the dash-node version bump (K2G-2).
- App: Settings > Authentication gains view, copy and "Randomize again" per service; the start-up
  reminder gains the one-tap "Resolve"; Material 3, accessibility (K2G-3), light and dark, and all
  UI strings translated or parked in the one tracker (K2G-4).
- Provisioning: randomize at provisioning with an acknowledge-only dialog, so the factory-password
  reminder does not appear on a fresh box.
- Design, rationale and the decided options: see `ADR-K2GO-649-random-service-passwords.md`. The reversal of
  ADFA-5044 and the one-source-per-fact design (ENG-1) are decided in the ADR.

## Steps to QA

Baseline (current main or the published version):
1. Flash or seed a box. Open Settings > Authentication. Confirm no service password is shown and the
   factory-password reminder appears.

Change:
1. Fresh box: confirm each service has a random password (not `changeme`), that it signs in, and that
   Settings > Authentication can view and copy it.
2. "Randomize again" on one service: the value changes, the old value no longer signs in, and the new
   value is shown only after the verify.
3. Force a mismatch (change the password by another path): confirm the view shows no value and offers
   repair, never a stale value.
4. "Resolve" from the reminder: confirm every affected service is randomized and the reminder clears.
5. "Reset to factory default": confirm the warning names the exposure, the default returns, and the
   reminder returns.
6. Light and dark, and TalkBack on the view, copy and randomize controls (K2G-3).

## Evidence

Before and after on the same device: the reminder and the empty state (baseline), then the random
value, a copy, a regenerate, a forced mismatch, and a reset. Short screen recordings and cropped
screenshots (COL-7). No real password in any shared capture beyond the test box's own value.

## Notes

- No Epic (K2G-10).
- Privacy: no new egress; the credentials API stays localhost-only (K2G-P5).
- The dash-node change bumps `package.json` and `CHANGELOG.md` in the same PR (K2G-2); current
  version 1.6.8.
