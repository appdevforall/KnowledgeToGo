# Implementation plan - per-box random service passwords

Design and rationale: `ADR-random-service-passwords.md`. Ticket draft:
`random-service-passwords-ticket-draft.md`. This plan is the technical detail (local, COL-3); Jira
gets only the extract in the ticket draft.

Ground truth in the code today:
- Box: `static/dashboard/sockets/passwords.ts` (`apply`, `setServicePassword`, `resetPassword`,
  `changePassword`, `passwordStatus`, `passwordFits`, the per-service `busy` lock),
  `static/dashboard/sockets/credentials.ts` (the store, `describeCredential` with the ADFA-5044
  rule), `static/dashboard/routes.ts` (the `/credentials/:service*` routes).
- App: `controller/app/src/main/java/org/appdevforall/k2go/auth/` (domain `AuthNotice`,
  `PasswordState`, `PasswordRule`; data `CredentialsClient`, `PasswordRepositoryImpl`,
  `FactoryReminderStore`; presentation `AuthNoticeController`, `ServicePasswordSection`,
  `ServicePasswordViewModel`).

## Layer 1 - box (dash-node)

1. Generator (`passwords.ts`, pure, unit-tested):
   - A strong random password from a cryptographic source (`crypto.randomInt` or
     `crypto.randomBytes`), never `Math.random`.
   - Alphabet: unambiguous alphanumeric (drop `0 O 1 l I`), length about 20. Long enough to pass
     every service minimum, Forgejo's included.
   - Guarantee at least one letter and one digit by construction, then shuffle, so
     `hasLetterAndDigit` always holds.
   - Gate the output through the existing `passwordFits(service, pw)` so the rule has one source;
     regenerate on the (near-impossible) miss. Inject the random source for deterministic tests.

2. `randomizePassword(service)` (`passwords.ts`):
   - Reuse `apply(service, cred, save, deps)`: generate, `setServicePassword`, save the copy with
     the provenance mark, then one `probe` to report `verified`.
   - Take the same `exclusive(service, ...)` lock. Refuse an env-managed credential, as
     `changePassword` and `resetPassword` do (`notEnv`).
   - Return `{ verified, username, password }`. The route returns `password` only when `verified` is
     true (the in-sync moment).

3. Provenance mark (`credentials.ts`):
   - Extend the stored entry with a provenance field (for example `generated: true`). `setCredential`
     writes it for a randomize; a manual override through the existing `/credentials/:service` POST
     writes `generated: false` (or omits it). The tolerant `readStore` already ignores unknown keys,
     so older files still read (a missing mark means not app-generated: fail safe, no reveal).
   - This is one new fact (provenance) with no existing owner (ENG-1). It is not a second truth about
     "in sync": in-sync stays a live probe.

4. Reveal (recommended transport: a dedicated endpoint):
   - A box function that runs one in-sync `probe` and returns the stored value only when the state is
     `ok` and the entry is app-generated; else a typed error (`mismatch`, or a not-generated error).
   - Route `GET /credentials/:service/reveal`, `Cache-Control: no-store`. `409` on mismatch, a
     distinct code when the entry is not app-generated, `503` on unreachable.
   - Do not fold the value into `GET /credentials/:service/status` (the start-up poll), to keep the
     secret out of a response the user did not ask to reveal (ADR, reveal transport).
   - Leave `describeCredential` for the non-secret view (username, origin, isDefault). Decide whether
     to drop its ADFA-5044 factory-password prefill: under the new model the factory default is
     rarely in place, so the prefill is mostly dead; dropping it completes the reversal. Keep it only
     if a current sign-in form still needs it (check callers of `describeCredential.password`).

5. "Randomize all" convenience:
   - Either an app loop of per-service `randomize` calls (simplest, the per-service lock stays), or a
     box route `POST /credentials/randomize-all` that runs them in sequence and returns a per-service
     result. Prefer the app loop unless the provisioning step (Layer 3) wants one box call.

6. Routes (`routes.ts`): add `POST /credentials/:service/randomize` and the reveal above. Mirror the
   error shape of the existing password routes (`sendPasswordError`, `httpStatusFor`).

7. Version (K2G-2): bump `static/dashboard/package.json` 1.6.8 -> 1.6.9 and add the top
   `CHANGELOG.md` line in the same PR. Propose the exact bump to the maintainer if this ships in more
   than one PR.

8. Box tests (mirror `passwords.test.ts`, `credentials.test.ts`):
   - Generator: passes `passwordFits` for kolibri, calibre and forgejo (with a high Forgejo minimum);
     always has a letter and a digit; expected length and alphabet; uses the injected random source.
   - `randomizePassword`: set -> save(generated) -> verify; the `busy` lock; env-managed refused;
     reveal returns a value only when `ok` and app-generated, and no value on `mismatch` or for a
     manual override.
   - Route tests: randomize returns the value only when verified; reveal gating; error codes.

## Layer 2 - app (Settings > Authentication and the reminder)

1. `CredentialsClient` / `PasswordRepositoryImpl` (data): add calls for randomize and reveal. Keep
   the app a thin client: the box does the work, the app renders state (as `ServicePasswordSection`
   already does).

2. `ServicePasswordSection` / `ServicePasswordViewModel` (presentation): add, per service:
   - "View password": shows the value only when the live state is `ok` and the entry is
     app-generated; otherwise the control is hidden or disabled with the reason. The value comes from
     the reveal call (or the randomize response), never from a stored flag.
   - "Copy password": copies to the clipboard; a short confirmation.
   - "Randomize again": calls randomize; on `verified` shows the new value; on a transient
     non-verified result shows "verifying" and lets the user refresh, revealing once in sync.
   - Keep "Change password" and "Repair" as they are.
   - Strengthen "Reset to factory default": the destructive confirm (it already uses `BrandDialog`
     destructive) names the exposure ("this puts back the published password that everyone knows; the
     reminder will return").

3. The reminder (`AuthNoticeController`, domain `AuthNotice`): add a one-tap "Resolve" to the
   `FACTORY_PASSWORD` notice. It randomizes every named service in sequence, then shows the new
   values (or opens Settings > Authentication with them visible). `MISMATCH` keeps the repair path.
   Any new decision logic (for example "is a Resolve offered") goes in the pure `auth/domain` layer
   and is unit-tested.

4. UI rules (K2G-3): Material 3 components and theme colors (no hex); the view and copy controls are
   icon buttons with a `contentDescription`; the "View" toggle exposes its open/closed state to
   TalkBack; 48 dp touch targets; type scale from the Material 3 appearances; verify light and dark
   on a device.

5. Strings and l10n (K2G-4): new strings for View, Copy, Copied, Randomize again, the Resolve label,
   the reset warning, and (if chosen) the provisioning acknowledge dialog. Translate to all 33
   locales or park in `res/values/strings_untranslated.xml` and migrate before merge. No text built
   in code; values in numbered placeholders. `strings.xml` edits additive and append-only.

## Layer 3 - optional provisioning randomize (open decision)

If chosen: at the "preparing your box / customize your box" step, after the services are seeded and
reachable, randomize every service password, then show an acknowledge dialog ("for security, the
default passwords were replaced with real ones; you can view, reset or change them in
Settings > Authentication"). Then the `FACTORY_PASSWORD` reminder never appears on a fresh box.

Lifecycle care (ENG-3): trigger only after the seed and server-up; a service that is not reachable
yet stays on its seed and is caught later by the Resolve button (fail safe, do not block setup);
show the acknowledge once, and only when something was actually changed; randomizing an
already-random box is harmless but should not re-show the dialog.

Note the coupling: "the factory password never appears" needs this provisioning step. Without it, a
fresh box still runs on the public default until the user taps Resolve (same as today, one tap to
fix), so the "always random" promise holds only from the Resolve or provisioning moment onward.

## Tests summary

- Box: generator and `randomizePassword` unit tests; reveal-gating tests; route tests. No emulator.
- App: pure `auth/domain` unit tests for any new decision (Resolve offered; revealable =
  app-generated and in sync). `PasswordRuleTest` and `AuthNoticeTest` stay green; extend as needed.
- Device: K2G-REC-1. This touches auth state across services, so two phones (one old or slow, one
  new), light and dark, and TalkBack on the new controls.

## Open decisions for the maintainer

1. Reveal scope: (a) reveal only app-generated random passwords (recommended; mark them in
   `credentials.json`), or (b) also reveal manual overrides. Recommendation (a): a user-chosen
   password is already known to the user, so showing it only adds exposure; ADFA-5044 keeps that
   case closed.
2. When to randomize: (a) at provisioning with an acknowledge dialog, so the factory reminder never
   appears, or (b) only on the Resolve button, leaving a fresh box on the public default until the
   user acts. "Always random out of the box" needs (a).
3. Reset to factory default: keep it (recommended, it is an escape hatch and already exists through
   `resetPassword`) or drop it. If kept, how strong the warning: the recommendation is a destructive
   confirm that names the exposure and warns that the reminder returns.
4. Reveal transport: a dedicated user-triggered reveal endpoint (recommended, least exposure) or fold
   the value into the status poll (rejected in the ADR for broader exposure).
5. `describeCredential` ADFA-5044 prefill: drop the factory-password prefill to complete the
   reversal, or keep it if a current sign-in form still reads `describeCredential.password` (verify
   the callers first).
