# ADR-random-service-passwords : Per-box random service passwords, viewable when in sync

- Status: Proposed
- Date: 2026-12-14
- Ticket: K2GO-XXXX (draft, not yet created; see the ticket draft next to this file)
- Author: AppDevForAll
- Reverses: ADFA-5044 (the UI never shows a custom service password)
- Open sub-decisions resolved by the maintainer on 2026-12-14; folded into the Decision below.

## Decision in one line

K2Go gives each box a strong random admin password per service instead of the published factory
default, and lets the user view and copy that password in Settings > Authentication, but only after
the box confirms the stored copy signs in (in sync). It never shows a password that is not in sync.

## Context (facts)

- Each box service (Kolibri, Calibre-Web, Forgejo) is seeded with a first admin account on every
  install path (K2G-11). The seed uses a published default password: `Admin` / `changeme` for
  Kolibri and Calibre-Web, `k2goadmin` / `changeme` for Forgejo (`credentials.ts` DEFAULTS). This
  default is public and documented in IIAB.
- Today the app detects "the service still takes the public factory password" and shows a start-up
  reminder (`AuthNotice.FACTORY_PASSWORD`). The user then opens Settings > Authentication and
  changes each password by hand (`ServicePasswordSection`).
- The box already has unconditional write authority over each service admin password. It runs the
  service's own admin tool as root: Kolibri `FacilityUser.set_password`, Calibre-Web a direct
  `app.db` UPDATE with the same hash as `cps.py -s`, Forgejo
  `admin user change-password --must-change-password=false` (`setServicePassword` in
  `passwords.ts`). `resetPassword` works even when nobody knows the current password.
- One source per fact is already honored (ENG-1). The service database holds the real password.
  `/library/dashboard/credentials.json` holds only the copy that auto-login needs (0600, atomic
  write). "In sync" and "factory default in use" are never stored: each check is a live sign-in
  (`passwordStatus`). The change order is set in the service, then save the copy, then a sign-in
  reports `verified`. If the process dies between the set and the save, the next status reports
  `mismatch` and the user repairs it.
- The password rule has one source: `passwordFits(service, pw)` = at least `minPasswordLength`
  characters and at least one letter and one digit. Forgejo can ask for more
  (`[security] MIN_PASSWORD_LENGTH` in `app.ini`, default 8); K2Go's own minimum is 6. The app
  reads the rule from the box in the status, so it does not duplicate it.
- ADFA-5044: `describeCredential` never returns a custom password to the UI. It returns the
  password only while the service is still on the factory default, so a sign-in form can prefill
  the whole published default. The stated reason: that case exposes no real secret (the default is
  public) and the API is localhost-only.
- The credentials API is localhost-only. dash-node binds the loopback; the webview and the app
  reach it on the device. No service password leaves the phone (K2G-P5).

## Decision

1. The password is always random, never the published default. After the seed creates the account,
   K2Go rotates the password to a strong random value and saves the copy. The published default is
   a seed value that the box leaves behind at once, not a value the box keeps.

2. A new box operation `randomizePassword(service)` reuses the existing `apply` path: generate a
   strong random password, set it in the service, save the stored copy, then one sign-in to report
   `verified`. It takes the same per-service exclusive lock as `changePassword` and `resetPassword`.
   The generator produces a value that `passwordFits` accepts for every service, Forgejo's minimum
   included, with at least one letter and one digit guaranteed, from a cryptographic random source.

3. Reveal rule (firm). The user can view and copy a password, but the box returns the value only
   when two facts hold together:
   - the stored copy signs in now (live state `ok`, the real in-sync fact, never a stored flag);
   and
   - the entry is app-generated (see point 4).
   On `mismatch` the box returns no value; the UI offers the existing repair path instead. So the
   UI never shows a value that is not the live secret. The value shown is the stored copy, returned
   only after the same probe that confirms it signs in. The moment just after `randomizePassword`
   returns `verified` is one such moment, so that response may carry the new value for the immediate
   view; a later view asks the box again and is gated the same way.

4. Reveal scope: app-generated only. Each `credentials.json` entry records whether K2Go generated
   it or the user typed it (a new provenance field, for example `generated: true`). The box reveals
   the value only for an app-generated entry. A password the user chose and typed stays
   non-revealable, as ADFA-5044 keeps it today: the user already knows it, and storing-then-showing
   a user's own secret adds exposure for no benefit. An app-generated password is the opposite: the
   box created it, the user has never seen it, and the user must be able to learn it to use the
   service.

5. Randomize at provisioning. On a fresh box, after the services are seeded and reachable, K2Go
   randomizes every service password, then shows an acknowledge dialog only: it is informative, not
   an action. It says the box is protected with different random passwords, and that the user can
   view, change or reset them in Settings > Authentication. The factory-password reminder then does
   not appear on a fresh box; it appears only on an older box, after a reset to factory, or for a
   service added later.

6. The existing start-up reminder stays, and gains a one-tap "Resolve" action for the cases where it
   still appears (point 5). Resolve randomizes every affected service at once (one
   `randomizePassword` per service, in sequence), then shows the new values, each already verified
   in sync. The existing dismiss ("not now, do not show again", the `factoryRemindersOff` store)
   stays, so a user who does not want to act now can hide it. Randomizing again is the cheap answer
   to a leak: if someone copied a password, the user taps Resolve or "Randomize again", copies the
   new values, and the old copy is now dead.

7. "Reset to factory default" stays for version 1 (it already exists through `resetPassword`; reuse
   what exists, few changes). It puts the published default back, so it re-exposes the strictly
   worse state and makes the factory-password reminder return. It therefore keeps a destructive
   confirm that names the exposure in plain words. A later version may revisit it.

### Why this reverses ADFA-5044

ADFA-5044 says the UI must not show a custom service password. This decision shows an app-generated
random password in Settings > Authentication. The reversal is safe, and is a net security gain, for
three reasons:

- The published default is strictly worse than any stored random. The default is known to the whole
  world before the box exists. A stored random is known only to someone with local access to the
  box. Moving from "ship the public default and nag" to "always random, viewable locally" lowers
  exposure.
- Anyone who can reach this localhost-only API already has code running on the box, and the box
  already holds root write authority over every service password (`setServicePassword`,
  `resetPassword` need no current password). Such an actor can already read or reset any password.
  Showing an app-generated value in Settings does not widen what they can do.
- The reveal adds no egress (K2G-P5). The credentials API stays localhost-only. The value never
  leaves the phone except by the user's own copy action.

ADFA-5044's protection is kept for the one case it was really about: a password the user chose
themselves is still never shown (point 4).

## Options considered

### Option A (chosen): always random, viewable when in sync, with regenerate

| Dimension | Assessment |
|-----------|------------|
| Security  | High. No public default left in use; regenerate kills a leaked copy in one tap. |
| Reuse     | High. Reuses `apply`, the exclusive lock, the live-probe in-sync model, `passwordFits`. |
| New state | One new fact: per-entry provenance (`generated`). It has no existing owner (ENG-1). |
| UX        | The user can learn the real password to sign in to a service directly, and rotate it. |

Pros: removes the public default from normal use; one source of truth kept; a clear leak response.
Cons: reverses ADFA-5044 for app-generated entries; the reveal path is a new surface to review.

### Option B (rejected by the maintainer): no view, user sets their own password any time

| Dimension | Assessment |
|-----------|------------|
| Security  | Medium. The box still ships the public default until the user acts; many users never act. |
| Reuse     | High. `changePassword` already exists. |
| New state | None. |
| UX        | The user must invent and remember a password for each service; no view, no copy. |

Pros: keeps ADFA-5044 unchanged; no reveal surface. Cons: leaves the public default live by
default; gives the user no way to see the strong value the box could have made, so most boxes stay
on the published password. The maintainer rejected this in favor of Option A.

## Reveal transport (decided 2026-12-14: the dedicated endpoint)

Two ways to return the value only when in sync:

- Chosen: a dedicated reveal that the user triggers (for example
  `GET /credentials/:service/reveal`). It runs one in-sync sign-in and returns the value only when
  the state is `ok` and the entry is app-generated, else a `409` (`mismatch`) or a not-generated
  error. The secret appears only in the response to an explicit user action, so exposure is least.
  The cost is one sign-in per reveal, bounded by human taps and well under Calibre-Web's limit (3 a
  minute, 40 a day).
- Rejected: fold the value into the existing status poll
  (`GET /credentials/:service/status`). It needs no extra sign-in, but `AuthNoticeController` calls
  that status for every service at start-up, so the secret would ride a response the user did not
  ask to reveal. Broader exposure for a small saving. Not chosen.

## Consequences

- Easier: a fresh box no longer runs on a world-known password: randomize runs at provisioning
  (point 5); the user can view, copy and rotate each password; a leak has a one-tap answer.
- Harder: the reveal is a new path that must stay gated on the live in-sync fact and on app-generated
  provenance. A future change near `credentials.ts` or `passwords.ts` must not reveal a value on a
  stored flag, and must not reveal a manual override.
- To revisit (later version, not version 1): whether to keep "reset to factory default" as it is, or
  change it; the maintainer chose to keep it unchanged for version 1 (point 7).
- Follow-up when accepted: on a real ticket and a PR this ADR moves to Status Accepted and is
  renamed `ADR-K2GO-XXXX-random-service-passwords.md`, and the dash-node version bumps per K2G-2.
