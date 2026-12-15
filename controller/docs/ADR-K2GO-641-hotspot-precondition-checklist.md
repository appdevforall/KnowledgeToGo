# ADR-K2GO-641 : the hotspot precondition checklist (one owner, one component)

- Status: Accepted
- Date: 2026-12-13
- Ticket: K2GO-641 (parent K2GO-3)
- Author: AppDevForAll

## Decision in one line

The hotspot's missing preconditions are computed by one pure-JVM rule and shown by one shared
Material 3 checklist used by Connect, Clone and Content Exchange Share. Each row enables one system
toggle, the checks turn green on their own, and the window never traps the user: a red "Back to
Library" button and system Back always offer an exit.

## Context (facts)

- Three screens start the hotspot: `redesign/ConnectFragment`, `redesign/CloneFragment` and
  `contentexchange/presentation/ContentShareFragment`. They share `hotspot/LocalHotspotManager`,
  `hotspot/HotspotMode` and `hotspot/HotspotPermissions`.
- Today the precondition handling is split and inconsistent across the three screens:
  - Wi-Fi off on a Wi-Fi-Direct device: `LocalHotspotManager.start()` publishes `NEEDS_WIFI` and the
    screen shows `hotspot/presentation/WifiOffPrompt`, a dialog with `setCancelable(false)`. The
    user cannot reach Library, Clone or Settings, and even system Back is blocked. It is a dead-end.
    Observed on the Oppo CPH2557 (Android 15, API 35), 2026-12-13.
  - Permission or Location denied: an inline "Couldn't start the hotspot" with the hint "Turn on
    Wi-Fi and grant the permission, then try again." When the real blocker is Location services off
    (not Wi-Fi, not the permission), the hint is misleading. Measured on the Huawei JKM-LX3 (Android
    9, API 28), 2026-12-13: Wi-Fi on, ACCESS_FINE_LOCATION granted, Location services off ->
    `startLocalOnlyHotspot denied: Location mode is not enabled.`; turning Location on -> hotspot up.
    The screen also keeps the "Available while the app is open." caption in the failed state.
- Precondition by API level (startLocalOnlyHotspot and Wi-Fi Direct group):
  - API 32 and below: Location services ON, plus ACCESS_FINE_LOCATION.
  - API 33 and above: NEARBY_WIFI_DEVICES. Location services is NOT required.
  - The fixed-credential Wi-Fi Direct path needs Wi-Fi ON on every Wi-Fi-Direct device, any API.
- `HotspotPermissions` already requests the runtime permission (FINE on <=32, NEARBY on 33+) through
  a launcher in `ensure()` and `choose()`, with an ask-once guard. The runtime prompt appears in
  time (maintainer's experience; code-confirmed). The system TOGGLES (Wi-Fi, Location services)
  have no runtime prompt; only Settings flips them.
- `LocationManager.isLocationEnabled()` (API 28+) reads the toggle reliably. The secure settings do
  not: EMUI reports `location_mode=null` with `providers=gps` (inconsistent).

## Decision

1. One source per fact (ENG-1). A pure-JVM domain rule computes, from (SDK, Wi-Fi on, Location
   services on, Wi-Fi-Direct supported), the ordered list of UNMET preconditions that have no
   runtime prompt, that is the system toggles. The runtime permission (FINE or NEARBY) stays on the
   existing launcher and is NOT a checklist row: it already has a better native prompt. The rule is
   unit-tested and uses no Android types.
   - Rows by API: API 32 and below -> Wi-Fi (if off) then Location services (if off). API 33 and
     above -> Wi-Fi (if off). Location services is not a row on 33+ (not required); NEARBY is not a
     row (the launcher covers it).

2. One shared presentation component renders the list, a Material 3 window. Connect, Clone and
   Content Exchange Share show the same component; no per-screen precondition logic. This removes the
   split above and the Connect-versus-Clone drift risk.
   - Each row: an empty circle, the requirement name, and an "Enable" button that opens exactly the
     right Settings surface: Wi-Fi -> the floating `Settings.Panel.ACTION_WIFI`; Location ->
     `ACTION_LOCATION_SOURCE_SETTINGS`. When the toggle flips, the row shows a green check and the
     Enable button hides.
   - Live auto-advance: a `WifiManager.WIFI_STATE_CHANGED` receiver and a
     `LocationManager.MODE_CHANGED` receiver (registered `RECEIVER_NOT_EXPORTED`) re-evaluate the
     rule and update the checks the instant a toggle changes. The receivers cache no state: they are
     triggers only (ENG-1 clean). The Location check reads `LocationManager.isLocationEnabled()`, not
     the secure settings.
   - When every row is green: show the checked state briefly (about 2 seconds), dismiss, and start
     the hotspot.

3. Never trap the user. The window is not `setCancelable(false)`. A red Material 3 SECONDARY button
   "Back to Library", system Back, and a scrim dismiss all return to Library. A share screen with no
   hotspot cannot do its job, so the one consistent exit is Library. The host bottom navigation is
   not blocked. This fixes the dead-end observed on the Oppo.

4. The subtitle tells the user how to RETURN, not what to tap in the app, because the checks update
   themselves and Android 10+ cannot pull the app to the foreground: "Tap Enable, turn it on, then
   tap Back. The check turns green by itself." Wi-Fi uses the floating panel and returns on dismiss;
   Location is the full-screen Settings activity and needs Back.

5. Two UX fixes ride this slice: remove the "Available while the app is open." caption in the failed
   state, and retire the misleading "Turn on Wi-Fi and grant the permission..." hint (the checklist
   replaces that dead-end message).

### Shape (layered, feature package `org.appdevforall.k2go.hotspot`)

- `domain/`: `HotspotPrereq` (WIFI, LOCATION), `HotspotPrereqs` (the rule:
  `requiredFor(sdk, wfdSupported)` and `missing(state)`), a small input holder. Pure JVM,
  unit-tested.
- `data/`: live-state adapters (`WifiManager` / `LocationManager.isLocationEnabled()`) and the
  per-row Settings intents.
- `presentation/`: the shared Material 3 checklist window plus its two receivers. The three
  fragments show it in place of `WifiOffPrompt` and the denied inline message.

## Consequences

- One place answers "what does the hotspot need?"; Connect, Clone and Content Exchange Share cannot
  drift.
- The checklist is minimal by construction: it lists only live-unmet toggles, so the common case
  (Wi-Fi on) shows no window, and a 33+ phone shows at most one row (Wi-Fi).
- The user is never trapped: there is always an exit to Library.
- This replaces `WifiOffPrompt` and the earlier "wait for Wi-Fi to come on" receiver idea. The
  `NEEDS_WIFI` phase feeds the Wi-Fi row.
- The old "Use Android hotspot" choice is dropped on purpose (maintainer, 2026-12-14). That choice
  started a LocalOnlyHotspot with a random, per-session name and password on a Wi-Fi-Direct phone
  with Wi-Fi off. The checklist steers the user to turn Wi-Fi on so the fixed-credential Wi-Fi Direct
  path runs (a stable QR), which is the point of K2GO-641. A phone without Wi-Fi Direct still uses
  LocalOnlyHotspot automatically (no prompt), so this only affects a Wi-Fi-Direct phone whose user
  will not turn Wi-Fi on; that user now leaves to Library instead of getting a random-credential
  hotspot.
- NEARBY and FINE keep their native runtime prompt. A permanently denied permission is a rare edge,
  out of this row set; a later, measured decision may add an App-info deep link if it strands users.
- No new shared mutable state and no new permission. The receivers and the Settings intents use
  permissions the app already holds.
