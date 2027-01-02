# CLAUDE.md — Project guardrails for KnowledgeToGo

## Language

All **code, comments and documentation** are written in **English**, to
standardize across contributors and users worldwide.

Conversations / interactions with a contributor may happen in their **native
language** (e.g. Spanish). Reason in the contributor's language if helpful, but
every committed artifact ships in English.

---

## Architecture: layered design is mandatory for new code

The app started as a POC and has **no layering** today (UI, business and data
logic are mixed in large fragments/activities). We are migrating to a layered
(Clean Architecture) design: **Presentation → Domain ← Data**.

Golden rule — dependency direction always points **inward**:

- **Presentation** (Fragments/Activities, `ViewModel`, view state, formatting)
  depends on Domain.
- **Domain** (entities, use cases, repository **interfaces**) depends on
  **nothing**. No `android.*`, no `androidx.*`, no `java.net`, no HTTP, no JSON
  framework. It must be unit-testable on a plain JVM.
- **Data** (repository **implementations**, remote/local data sources, DTOs,
  catalogs, caches) depends on Domain and implements its interfaces.

Hard requirements for any new or migrated code:

1. **Do not** put Android or networking dependencies in the Domain layer.
2. New features live in their own feature package, split by layer
   (`<feature>/domain`, `<feature>/data`, `<feature>/presentation`).
3. Business rules (validation, fallbacks, "what counts as valid") belong in
   **use cases**, not in the UI or the data source.
4. The UI observes state from a `ViewModel`; it does not fetch or format data
   itself.
5. No DI framework is required yet — wire dependencies by hand (constructors /
   a small factory). Introducing Hilt/Dagger is a separate, explicit decision
   (write an ADR first).

---

## Strangler-fig migration policy (do not stop feature work)

We do **not** freeze development for a big-bang rewrite. We strangle the legacy
incrementally:

- **New code** is written in the layered architecture from day one.
- **Legacy code** is migrated **when we touch it** — the boy-scout rule: leave
  the code better than you found it. Each fix/feature that touches a god class
  should peel a small, well-defined slice into the new structure.
- Prefer **small seams**: connect new layered code to the legacy through one or
  two narrow call sites rather than rewriting a whole screen at once.
- A specific module **may** be frozen briefly while it is being migrated (to
  avoid changes landing on top of a half-done migration). This is different from
  a global freeze.
- Before migrating old code, confirm it is in scope for the current task. No
  unsolicited mass refactors.
- **Refactor-by-feature is the default:** every time we add or change a feature,
  we land it in the layered structure *and* peel the legacy code it touches into
  that structure in the same change. Feature work and refactoring advance together,
  in step with the phases in `controller/docs/TECH_DEBT_PLAN.md` — never as a
  separate "we'll clean it up later" task.

---

## Design coherence — don't add state to compensate for a missing owner

The server-lifecycle tangle (ADR-5343: ~17 tickets in ~8 weeks, each adding a state to
compensate for one missing owner) is the failure mode these rules prevent. Before adding code:

- **Before adding a state, flag, or guard, prove it is not a duplicate truth.** Does this fact
  already have an owner/source in the code? If you are re-deriving a value that lives in another
  layer, or adding a flag to paper over a race, STOP — that is a design signal, not a coding one.
  Raise it (a PR comment or an ADR); do not patch it locally.
- **One source per fact.** If two places answer the same question ("is the server up?", "is an
  install running?"), the fix is to unify the source, not add a third.
- **N tickets orbiting one file/concern is a redesign signal, not another patch.** If a file
  accumulates many ticket references on the same concern — `K2GO-XXXX`, or `ADFA-XXXX` in history
  predating the Sep 2026 project move (check `git log`/`git blame`) — raise
  an ADR before adding patch N+1.
- **Prefer removing over adding.** A change that introduces a distinct state must justify in the PR
  why it is not a duplicate truth or a race compensator.
- **The code-review second pass is a standing pre-merge gate, not reactive.** On every PR, beyond
  the form pass, run the two depth questions: does this add a second place that knows the same
  thing? does the structural fix have a lifecycle (who sets it, who clears it, what if the process
  dies)? When a *fact* is missing (not a case), the fix is usually a design change — surface it.

---

## Working in parallel (coordinating features on one repo)

We often have more than one feature in flight at once on this single repo. To keep
two layered migrations from colliding, follow these rules:

- **One feature = one package = one branch/PR.** Each feature owns
  `org.iiab.controller.<feature>/{domain,data,presentation}`. Code inside a feature
  package is private to that feature, so two features in different packages almost
  never produce merge conflicts. Keep new code there, not in shared classes.
- **Know the conflict hotspots:** the files many features must touch: the god
  classes (`install/presentation/InstallService`, `redesign/CloneFragment`,
  `redesign/SetupProgressActivity`, `redesign/LibraryActivity`), `InstallationPlanner`,
  anything in `util/`, `build.gradle`, `AndroidManifest.xml`, and `res/values/strings.xml`.
  Edits to these must be **additive and minimal**: add a new overload/method/string
  rather than changing an existing signature; don't reformat or reorder surrounding
  code; keep the diff as small as the change allows.
- **One migrator per legacy class at a time.** Two branches must not both carve up
  the same god class in parallel. If feature B needs a class that feature A is
  actively migrating, B coordinates with A or waits — use the brief module freeze
  from the strangler policy, and record who is migrating what in the Design map
  below (it doubles as the coordination ledger).
- **Shared contracts land first.** If two features need a common domain type or
  port, define and merge that small interface on its own first, then both features
  build against it. Don't duplicate it on two branches.
- **One place for strings; no per-feature string files.** All UI strings end in
  `strings.xml` (with all locale values). Do NOT create `res/values/strings_<feature>.xml`
  files. A scattered per-feature file is more dangerous than a single tracker: to
  find a string you must first know which feature owns it, and the last feature
  added is exactly the one you do not know to look in -- so strings get lost. The
  ONLY external string file is `strings_untranslated.xml`: the single, always-known
  WIP tracker for strings that are user-facing but not yet translated (see the l10n
  conventions). Park a WIP string there while you work, then migrate it into
  `strings.xml` (all locale values) before the PR merges. A PR closes fully
  integrated, so `strings_untranslated.xml` should be near-empty when the next PR
  opens -- never a growing pile. Edits to `strings.xml` stay additive and append-only
  (never reorder existing keys) to keep parallel-branch collisions trivial to
  resolve; discoverability wins over collision-avoidance.
- **Wire dependencies by hand, per feature.** Each feature has its own
  `…ViewModelFactory` / small factory. There is no shared DI graph for everyone to
  edit (introducing Hilt/Dagger is a separate ADR), so composition roots don't
  become a contention point.
- **Integrate often.** Keep branches short-lived; rebase on `main` frequently and
  merge small. `main` moves under you — small, frequent integration keeps conflicts
  tiny. Don't sit on a long-lived branch that touches a hotspot.
- **No new shared mutable static state.** It couples features logically even when
  the files don't conflict; prefer state encapsulated in a `ViewModel`.

## Branch, commit & PR naming (Jira-linked)

Every branch, commit, and PR in Knowledge to Go development is tied to its Jira issue
(`K2GO-XXXX`) so the work shows up automatically in that issue's **Development** panel.
Put the key in all three:

- **Branch:** `<type>/K2GO-XXXX-<short-kebab-description>` — `<type>` is the change kind
  (`feat`, `fix`, `chore`, `docs`, `style`, `refactor`).
  e.g. `chore/K2GO-150-footer-powered-by-iiab`
- **Commit:** start the subject with the key, then the conventional-commit form —
  `K2GO-XXXX <type>(<scope>): <description>`.
  e.g. `K2GO-150 chore(branding): footer adds "powered by IIAB"`
- **PR title:** same as the commit subject (`K2GO-XXXX <type>(<scope>): <description>`).

The key in the branch/commit/PR is what links the work back to the issue — keep it exact
(uppercase project key, hyphen, number). **Uppercase is required**: Jira does not recognise
`k2go-123`. For GitHub — unlike Bitbucket — a PR is linked by its **title or source branch
name**; a key in the commit message alone will not attach the PR. One issue can own several
branches/PRs.

**Project key history:** this project's issues moved from `ADFA` to `K2GO` on 1 Sep 2026.
Old `ADFA-XXXX` keys in existing branches, commits and PR bodies still resolve — Jira keeps
a permanent redirect — so historical references were deliberately left alone and must not be
rewritten. Use `K2GO-XXXX` for all new work. Note that the `ADFA` project still exists and
owns the work that did not move; its key must never be renamed or reused, or every redirect
breaks.

**Exception (keep Jira low-noise):** trivial, APK-neutral changes — typos, minor wording,
routine lint-baseline refresh — may ship as `docs:`/`chore:` commits **without** a per-edit
issue. Reference-worthy docs (plan refreshes, runbooks, ADRs) ride the PR of the work they
describe, or a single standing "Docs maintenance" issue — never a new per-edit ticket.
Rule of thumb: if a change does not add traceability, audit, coordination, or visibility,
it does not get a ticket.

**UI-affecting PRs:** mark any PR that changes user-facing UI or strings with the GitHub label
`ui` (set in the web UI when the PR is opened). The label is orthogonal to the conventional type:
the type (`feat`/`fix`/...) still carries the nature of the change; `ui` is an additional
cross-cutting tag (like `security` or `perf`), never folded into the type (no `feat+ui`, no bare
`ui` type). A PR with the `ui` label adds a "UI changes" section to its body that lists each
user-facing string added or changed (the new wording, and before -> after when changed) and notes
that light and dark were verified. This lets the UI auditor filter by the label and review the exact
words without reading the whole diff.

---

## Design map (keep this updated as we advance)

> Update this section whenever a slice is migrated, a layer is added, or a god
> class shrinks. It is the living picture of how far the layering has spread.

**Reference slice (DONE) — rootfs size (`org.iiab.controller.rootfs`)**
First feature built across all three layers; use it as the copy-paste template.

- `domain/` — `Rootfs` (entity), `RootfsTier`, `RootfsAbi`,
  `RootfsRepository` (port), `GetRootfsSizeUseCase` (validation + fallback rule).
  Pure JVM, unit-tested (`src/test/.../rootfs/domain`, `.../util`).
- `data/` — `RootfsRemoteDataSource` (HTTP read of the `latest_*.meta4`
  `<size>`, in-memory cache, returns `-1` on failure), `RootfsCatalog` (URL
  building + hardcoded fallback bytes + ABI detection), `RootfsRepositoryImpl`.
- `presentation/` — `RootfsViewModel` + `RootfsUiState` + `RootfsViewModelFactory`.
- `util/ByteFormatter` — shared, pure byte→human formatting.
- **Presentation wired (DONE):** `DeployFragment`'s projection UI now consumes
  `RootfsViewModel` directly — it observes the use-case result (live-then-fallback)
  and feeds the resolved OS size into the projection. `InstallationPlanner`
  exposes a `calculateProjectedSize(..., osSizeGb, ...)` overload for this UI path,
  so OS-size resolution lives in the presentation layer rather than the planner.
- **Legacy seam (retained):** `InstallationPlanner.resolveOsSizeGb()` still backs
  the older `calculateProjectedSize(...)` overload used by the non-UI install flow
  (which only needs the resolved companion-data filename). Removing it once the
  install flow stops depending on it is a future strangler step.

**Slice (DONE) — device architecture (`org.iiab.controller.deviceinfo`)**
Carved out while fixing the dashboard "device architecture" field (it showed the
app's ABI, so a 32-bit app on a 64-bit phone reported 32-bit).

- `domain/` — `DeviceAbiProvider` (port) + `GetDeviceArchUseCase` (rule:
  prefer the device's primary 64-bit ABI, else 32-bit, else generic). Pure JVM,
  unit-tested (`GetDeviceArchUseCaseTest`).
- `data/` — `BuildDeviceAbiProvider` reads `Build.SUPPORTED_*_ABIS` (device-level,
  not the app process), so it reports the real hardware arch.
- **Legacy seam:** `DashboardFragment` resolves the device-panel arch through this
  use case; `getTermuxArch()` (app/content ABI) is unchanged for modules, termux
  and debian arch.

**Slice (DONE) — sync credential validation (`org.iiab.controller.sync.domain`)**
First Phase-1 *security* slice (refactor-by-feature while closing tech-debt **S1**).
The peer-to-peer sync handshake carries host/port/user/pass in a scanned QR code;
those values were interpolated into `rsyncd.conf` and a `rsync://` URL with no
validation, allowing config-directive/URL injection.

- `domain/` — `SyncCredentialValidator` (pure JVM, no Android): the single rule
  for "what is a safe sync credential" — strict charsets for user/host, range
  check for port, control-char-free password, and an `isSafeConfigValue` guard
  for `rsyncd.conf` values. Unit-tested (`sync/domain/SyncCredentialValidatorTest`).
- **Legacy seam:** `SyncHandshakeHelper.parsePayload()` now validates at the QR
  parse boundary (returns `null` -> existing "invalid QR" toast), and
  `RsyncManager` re-checks defensively before writing the daemon config / building
  the client URL. Reusable by the remaining injection fixes (S4, D2) as they migrate.
- `data/ApkAbiReader` (K2GO-510): lists the `lib/<abi>/` folders of the APK that
  Clone "Send app" shares; `domain/ApkShareName.archLabel` names the file after them.
  **Legacy seam:** `CloneFragment.sharedApkName()`.

**Slice (DONE) — deploy module-name allowlist (`org.iiab.controller.deploy.domain`)**
Phase-1 security slice closing tech-debt **D2** (command injection). The install
queue interpolates a module name into a `sed/echo/runrole` command run as root
in the container; the name comes from the fixed `ModuleRegistry` catalog but
round-trips through SharedPreferences.

- `domain/` — `ModuleName` (pure JVM): `isAllowed(name, knownKeys)` = the name is
  a known catalog key AND matches `[a-z0-9_-]` (no shell metacharacters).
  Unit-tested (`deploy/domain/ModuleNameTest`).
- `ModuleRegistry.validYamlKeys()` is the single allowlist source (derived from
  `MASTER_ROSTER`).
- **Legacy seam:** `DeployFragment.processNextInQueue()` validates the popped
  module and fails closed (logs + skips) before building the command. The command
  structure is unchanged for legitimate modules.

**Slice (DONE) — archive extraction guard (`org.iiab.controller.deploy.domain`)**
Phase-1 security slice closing tech-debt **D11** (tar path-traversal). An imported
backup is untrusted; `TarExtractor` extracted without validating member names.

- `domain/` — `ArchiveEntry.escapesRoot(name)` (pure JVM): rejects absolute paths
  and `..` climbing above the destination root. Unit-tested (`ArchiveEntryTest`).
- **Legacy seam:** `TarExtractor` pre-lists entries (`tar -t`) and fails closed
  before extracting if any member escapes; the backup-creation `sh -c` pipe was
  single-quoted. Applies to all extractions.

**Slice (DONE) — ADB command guard (`org.iiab.controller.adb.domain`)**
Phase-1 security slice closing tech-debt **S4** (arbitrary on-device shell via ADB).

- `domain/` — `AdbShellCommand.isSafe(command)` (pure JVM): rejects shell
  metacharacters / control chars so only a single self-contained command runs.
  Unit-tested (`AdbShellCommandTest`).
- **Legacy seam:** `IIABAdbManager.executeCommand` validates and fails closed
  before opening the `shell:` stream.

**Slice (IN PROGRESS) — OTA self-updater (`org.iiab.controller.update`)**
Phase-1 security + functional redesign of the in-app updater (tech-debt **F15**).

- `domain/` — `UpdateCheck` (is the server build newer?) + `CertDigests.sameSigner`
  (pure signer-set comparison). Unit-tested.
- `data/ApkVerifier` — the downloaded APK must be signed by the same certificate
  as the running app (public certs only); rejects MITM/tampered or non-APK
  downloads before install.
- **Legacy seam:** `MainActivity` stages the APK privately, checks the download
  status, verifies the signature, handles the install permission, and registers
  the completion receiver NOT_EXPORTED. (PR A.) Presentation/progress UX = PR B.
**Slice (DONE) — backup import/restore validation (`org.iiab.controller.deploy`)**
Enforces the ABI-separation policy + rootfs sanity at the two untrusted gates.

- `domain/` — `ElfClass` (32/64 from an ELF header) + `RootfsArchive`
  (structural rootfs check + probe-binary picker). Pure, unit-tested.
- `data/RootfsArchiveValidator` — lists the tar, checks structure, probes one
  internal binary's ELF class vs the app ABI (`Process.is64Bit()`).
- **Seams:** import (`DeployFragment.importBackupSafely` rejects + deletes) and
  restore (`TarExtractor.startExtraction(..., validateRootfs=true, ...)` reusing
  the D11 listing). Hard-block on a definite wrong arch / non-rootfs.
- Identity manifest (soft): reads `installed-rootfs/iiab/.iiab-rootfs.json`
  (`docs/ROOTFS_MANIFEST.md`) when present (authoritative `kind`+`arch`); when
  absent, a non-blocking "manifest not found" alert + the ELF/structure fallback.
- Pending: the integrity `iiab-tree-sha256-v1` check (`Result.CORRUPT`, mirrors
  `tools/rootfs-builder/iiab_tree_hash.py`), the in-app backup-writer emitting both members, and
  the arbitrary-file attack-vector analysis.

**Slice (PR #760): signed rootfs trust (`org.appdevforall.k2go.download`)**
K2GO-554: an official signed download skips the archive listing pass.

- `domain/RootfsManifest` (pure JVM): strict parse of the manifest in the minisign
  trusted comment, and `judge` = integrity (bytes passed the SHA-256 check) + identity
  (authentic manifest names this file, size, sha-256) + the requested tier/ABI.
  `deploy/domain/ExtractProgress.trustedStreamTotal` lifts the gzip ISIZE past 4 GiB.
- `data/MinisignVerifier` checks only the global signature (no read of the tarball);
  `data/TrustedSigningKeys` pins the public key.
- **Legacy seam:** `Aria2Manager.signedManifestVouchesFor` (after DownloadVerifier) ->
  `InstallService` -> `TarExtractor` trusted single pass. ADR-K2GO-554 (Amendment 1).

**Slice (DONE): privacy switches (`org.appdevforall.k2go.privacy`)**
K2GO-559: Settings > Privacy, one switch per box service that contacts an outside server.

- `domain/`: `OutboundSwitch`, `PrivacyRepository` (port), `GetOutboundSwitchesUseCase`
  (installed, known services only; fixed order). Pure JVM, unit-tested.
- `data/PrivacyRepositoryImpl`: dash-node `/k2go-api/system/privacy`. The state lives in each
  service's own config (`static/dashboard/sockets/privacy.ts`); the app keeps no copy.
- `presentation/`: `PrivacyFragment` + `PrivacyViewModel` + factory. Entry: `SettingsFragment`.

**Slice (K2GO-571): library architecture (`org.appdevforall.k2go.arch`)**
One source per fact: the app ABI and the installed library's ABI (ADR-K2GO-571).

- `domain/LibraryArch` (pure JVM): ABI id <-> bits <-> Debian arch, and `canRun` = same width, or
  a 32-bit library on a 64-bit app when the phone runs 32-bit programs. Unit-tested.
- `data/InstalledLibraryAbi`: ELF class of a program in the installed tree, else its identity
  file. No cache. `data/AbiSource`: app ABI (`Process.is64Bit()`), 32-bit support, library ABI.
- **Seams:** Clone QR + gate (`CloneFragment`), restore/import identity + ELF checks
  (`RootfsIdentity`, `RootfsArchiveValidator`), signed-image check and backup companion
  (`DeepOpService`), backup identity + name (`BackupEngine`), 64-bit-only module gate
  (`ModuleCards.runsOn`), fresh-install arch (`SystemStateEvaluator.termuxArch`).

**Standard flow (K2GO-593): proot module install progress and download**
Maps (K2GO-394) and Forgejo use it; a new proot module follows it.

- `install/domain/`: `ModuleDownloadProgress` (the download bar state), `DownloadHold` (hold a box
  download on mobile data with no consent or with Keep offline; reuses `NetworkPolicy`),
  `ForgejoBinaryPin` (the version pin of one run). Pure JVM, unit-tested.
- `install/presentation/`: `ModuleDownload` owns one dash-node download job (start, pause, resume,
  cancel, hold; "who stopped it" lives only here). `ModuleDownloadRepository` is the one source of
  the download bar; `ModuleQueueRepository` stays the one source of the install bar.
  `InstallService.postModuleStart` is the one rule: a role with a task table starts at 0% before its
  download, so both bars show.
- `redesign/ModuleProgressPanel` + `view_k2go_module_progress`: install bar over download card, the
  same on every install screen; it keeps no state.
- dash-node: the download runs before `pdsm stop` (the stop also stops dash-node); the box resolves
  the URL and checks the file (`sockets/forgejo-bin.exec.ts`).
- A new module with a download: a dash-node job type, a pre-download step in `InstallService`, a
  task table in `assets/runrole/`, and the panel in its screen.

**Slice (K2GO-481 PR 1): Clone failure causes (`org.appdevforall.k2go.sync`)**
Each known failure names its cause and the phone that must act.

- `sync/domain/RsyncOutcome`: exit codes 5, 11, 30/35 get their own value (refused, disk, timeout).
- `sync/cable/domain/PathLoss` (pure JVM): with no path left, "this phone's Wi-Fi is off" or "the
  cable was the only path and it is gone"; else not known here. Unit-tested.
- `sync/cable/domain/ShareSessions`: the sender's "stopped" state (the last session failed, none
  open) on Wi-Fi or on the cable, read from its daemon log (one source with the Wi-Fi state).
- **Seams:** `ChunkedPull.fail` (receiver text), `CloneLinkRows` (sender rows), the Cancel
  confirmation in `CloneFragment`.
- PR 2 (recovery on the receiver): `sync/domain/CopyId` (4-character ID per share, in the QR) and
  `sync/domain/CloneMark` (the Clone part of the `InstallGuard` marker: live "CLONE <ID>", failed
  "DAMAGED:CLONE:<ID>:<cause>"; a dead receive reads as a failed copy). `sync/cable/domain/CopyStall`
  (no new byte for 120 s stops the copy) with `--timeout=60` and a silence watchdog per rsync in
  `ChunkedPull`. The rsync password files live in `noBackupFilesDir` (`RsyncManager.secretsDir`).
  Retry keeps the pairing code until it is refused or the share stops (`SyncListener.onFailed`).
  Next: PR 3 (status channel, decisions D1 to D3 and D6 taken on 2026-12-04).

**Slice (K2GO-661): route of each rsync run (`sync/transport/SenderRoute`)**
A bind of the app process to a Network does not pass to a child process, so Android routes rsync by
the default network: mobile data, when the Wi-Fi of the sender has no internet.

- `SenderRoute`: open one per rsync run, dial its `host()` and `port()`, close it at the end. It is
  direct when the default network reaches the sender, else a loopback `ShareRelay` on the Wi-Fi.
  `SenderRouteTest` fails when an rsync run dials the sender address itself.
- `SenderReach` opens its check on the Network that reaches the sender (`WifiNetworkBinder`).

**Slice: screensaver (`org.appdevforall.k2go.screensaver`)**
A phone that runs as a server keeps its screen on for hours: after an idle time with the app in
front, a dark moving drawing covers the screen against burn-in. It never locks the phone.

- `domain/`: `IdlePolicy` (the idle time: 15 to 60 min in steps of 15, 15 by default; show, restart
  the timer, or wait),
  `ScreenPlaces` (12 places of the drawing that reach every edge), `ScreensaverSettings` (port).
  Pure JVM, unit-tested.
- `data/ScreensaverPrefs`: SharedPreferences "screensaver" (`enabled`, `timeout_ms`), the one source
  of the choices. Settings > Theme writes it; a debug build can store a short time with `run-as`.
- `presentation/`: `IdleWatcher` (the one owner of "last input"; it wraps each window callback and
  takes the screen in front from `ForegroundActivityHolder`), `ScreensaverActivity` (window
  brightness 0.03, lowest refresh rate, no system bars, the screen kept on only on a charger,
  a tap closes it), `TraceView` (reads the logo paths from `splash_logo.xml`, no copy) with
  `TraceCycle` and `LogoRoles` (pure, tested).
- Settings: `apptheme/presentation/ThemeSettingsFragment` (Theme is a sub-screen: colour theme with
  `ThemeSettingsViewModel` over the `apptheme/domain` port `ThemePreference` (`data/AppThemePreference`
  on `AppThemeController`), then `ScreensaverSettingsSection` with `ScreensaverSettingsViewModel`: a
  switch and a 15-60 min slider).
- **Seams:** `IIABApplication` registers the watcher; a screen that must not be covered implements
  `ScreensaverBlocker` (today `PortalActivity` during a full-screen video; audio does not block, by
  decision). On a recreate `LibraryActivity` keeps the back stack that FragmentManager restores (it
  builds the tab only on a fresh start), so a Settings sub-screen comes back with its whole path.
- Known limits: input on a Dialog window or text from the soft keyboard (`commitText`) does not
  restart the idle time.

**Slice (K2GO-486): feedback button choice (`org.appdevforall.k2go.feedback`)**
The user can hide the round feedback button in Settings > Send feedback. One source for the choice.

- `domain/`: `FeedbackButtonSettings` (port; the button is hidden by default, K2GO-697) and `FeedbackButtonRule`
  (add, remove or keep the button on a screen). Pure JVM, unit-tested.
- `data/FeedbackButtonPrefs`: SharedPreferences "feedback_button" (`shown`).
- **Seams:** `FeedbackFab.installOn` keeps the placement of the screen and calls `refresh`, the one
  reader of the choice. The switch in `FeedbackFragment` writes the choice and calls `refresh`.

**Slice (K2GO-546): ZIM search (`org.appdevforall.k2go.zimsearch`)**
One search for the Wikipedia & ZIM content screens: it finds categories and files of the whole
catalog, in every language, from the categories screen and from the screen of one category.

- `domain/`: `SearchZimCatalogUseCase` (the one match rule: every word, any order, no case or
  accent; the user's language first; a limit with a total), `ZimCategory`, `ZimFile`,
  `ZimCatalogSource` (port). Pure JVM, unit-tested.
- `data/KiwixCatalogSource`: reads the loaded `KiwixCatalog` object and `KiwixCategories`; no copy.
- `presentation/`: `ZimSearchViewModel` (one per screen: query, "Only in <language>" filter, pages of
  50), `ZimSearchList` (the same result view on both screens), `ZimLanguageName`, `ZimPendingPicks`
  (search picks that wait for "Add to selection"; pure, unit-tested).
- **Seams:** `ZimLandingFragment.buildRows` and `ZimCategoryFragment.render` draw the results while
  the box has text. The selection stays the cart. On the categories screen a tap writes the cart; on
  the screen of one category every pick (own or other category) waits for "Add to selection", and
  leaving without the button drops the picks.

**Slice (K2GO-93): ZIM Medicine category (`org.appdevforall.k2go.zimcatalog`)**
The medical references of several mirror directories show together under one category.

- `domain/ZimCategoryRule` (pure JVM): the category that the screens show for one catalog file:
  "medicine" for the chosen medical references, else the mirror directory. Unit-tested, also
  against the baked catalog (`ZimCategoryRuleCatalogTest`).
- **Seams:** `KiwixCatalog.loadCsv` files an entry under its category and keeps the mirror
  directory in `"dir"`. `ZimSelection.resolve` builds the download id from that directory, and
  resolves a key saved under the old category. `KiwixGroups` and `KiwixCategories` add the group
  and the card.

**Slice (K2GO-647): module run list (`install/domain`)**
One source for the modules of a run: the install queue. `ModuleBatch` (a copy in SharedPreferences
that outlived its run) is removed.

- `install/domain/BatchOrder` (pure JVM): "done or queued by position" in the run, and "the run has
  a module that is not maps". Unit-tested.
- `ModuleQueueRepository.postStarted` sets the ordered list; every post of the run carries it in
  `ModuleQueueState.batch`; `postIdle` clears it. `InstallService` is the one writer.
- `ModuleQueueRepository.expectRun`: each hand-off of a run drops the verdict of the earlier run, so
  a screen never reads an old DONE as its own.
- `setup/domain/ServerWait` (pure JVM): the wait for the server after a run. A run asks for the server
  one time, and each wait is timed from the last moment the server was up. Unit-tested.
- The index observes the queue and `ServerStateRepository`, so a server that comes back redraws it.
  The `SetupProgressController` loop only starts work: it runs while `orchestrateStep` has more.
- **Seams:** `SetupProgressActivity` (rows, `moduleInSession`, `EXTRA_MODULE_RUN` from a Retry in
  `ModuleDetailFragment`), `ModuleInstallFragment`.

**Slice (K2GO-655): where a module install writes (`install/domain/ModuleWritePlaces`)**
One list of the folders that the stall watch of `InstallService` looks at: the folders of the shared
tools (apt, dpkg, pip, pipx, Ansible) for every module, plus the folders of the module. In the box
/tmp (`PRootEngine.boxTmpDir`) only the pip files count. A new module needs its folder here (a test
checks every card). Add only places that stay quiet while no install runs: a place
that always grows hides a real hang. Pure JVM, unit-tested.

**Slice (K2GO-658): random passwords on an old box (`auth/domain`)**
A box below dash-node 1.6.9 updates its dashboard first, then sets the random passwords.

- `dependency/domain/`: `DashNodeVersion` (the one version compare) and the minimum in
  `DashNodeRequirement`. `auth/domain/`: `SecurePasswordsUseCase` (set now, or update first),
  `SecurePasswordsFlow` (one service at a time; the list that waits for the update, in memory only)
  and `SecureOutcome` ("protected" needs a confirmation from every service). Pure JVM, unit-tested.
- `auth/data/SecurePasswordsRequests`: app-scoped owner of the request that waits; it takes the end
  signal of `DashboardRebuildService`, so it outlives the screens. `LibraryActivity` says how a wait
  ended; the other screens only read `waiting()` and ask the box again.
- `auth/presentation/UpdateWaitBar`: the bar of that wait; the numbers come from `DashboardRebuildService`.
- `auth/presentation/SecurePasswords`: the one entry point, and the one "is this box too old?".
- **Seams:** `AuthNoticeController` (first install, reminder), `ServicePasswordSection`, the
  Authentication list in `SettingsSubFragment`, `DashboardRebuild.startForFeature`.

**Slice: local rootfs mirror (`rootfs`)**
A phone gets the rootfs from a LAN copy of the R2 files: `filesDir/enable-local-rootfs` holds the
base URL. An expert tool in every build, like the terminal that writes the marker; no screen sets it.
The mirror is plain HTTP, so a signed gate runs first. Guide: `controller/docs/LOCAL_ROOTFS_MIRROR.md`;
fill script: `tools/rootfs-mirror/sync-rootfs-mirror.sh`.

- `rootfs/domain/`: `LocalMirrorUrl` (allow list for the base URL; `baseOf` a meta4 URL),
  `GetMirrorEditionsUseCase` (an edition counts when the mirror answers its pointer). Pure JVM.
- `download/domain/`: `RootfsManifest.judgeMeta4` (the signed `meta4=` equals the sha-256 of the
  fetched meta4, and the manifest names its file, size and sha-256 for the tier and ABI) and
  `MetalinkUrls` (every `<url>` names the mirror). Unit-tested.
- `rootfs/data/LocalRootfsMirror`: the one reader of the marker (no copy).
- **Seams:** `RootfsCatalog` (base URL), `Aria2Manager.fetchMetalink` (a meta4 that is not from the
  rootfs store must be TRUSTED before any download), `Step1SystemFragment` with
  `MirrorEditionsViewModel` (an edition the mirror does not serve cannot be selected).
- Source check before the wipe, for every source: a reinstall runs `Aria2Manager.sourceIsUsable` (the
  meta4, the signed gate for a mirror, one byte of the tarball through `download/data/TarballProbe`)
  before `pdsm stop`. A refusal erases nothing. `InstallService.EXTRA_OVER_DAMAGED`: over a damaged
  system, a refusal keeps the recovery dialog. Damaged bytes inside a tarball show only in the download.
- `download/data/NoRangeFallback`: a mirror server that sends no byte ranges (for example
  `python3 -m http.server`) gets one aria2 connection and no resume. It only adds flags at the end
  of the command, so the main download path does not change; remove the class and its one block in
  `Aria2Manager` to take it out.
- `proot/data/ResetScript`: the block of the terminal command `iiab --reset`. It gets and reads the
  Debian base before the wipe, and shows SUCCESS only when the setup ends with no error. The
  `TMPDIR` inside Debian has one source: `ProotEnvironment.GUEST_TMPDIR`. Unit-tested.

**Slice (K2GO-671): random passwords of a fresh box with no screen (`auth`)**
After a fresh install the box gets its random passwords also under the screensaver, after a relaunch
or after a process death. The screen only shows the result.

- `auth/domain/`: `FreshBoxSecuring` (when a service may be asked: its Home probe of this box run;
  the probe waits 30 s to 8 min, 5 probes; sign-ins after every answer; what a status means) and
  `FreshBoxLedger` (due services and the result for the screen). Pure JVM, unit-tested.
- `auth/data/FreshBoxStore`: SharedPreferences "fresh_box_passwords", the one record of "still due".
  `auth/data/FreshBoxPasswords`: the app-scoped owner. It runs on the reconciler tick
  (`ServerStateRepository`), reads `PlatformEvidence.lastSince` (the answers of this box run) and
  starts a new run only on a new launch (`EnvironmentProgress.launches()`).
- **Seams:** `InstallService.finishSuccess` arms it (stored before SUCCESS), `IIABApplication`
  starts it, `LibraryActivity.maybeCheckAuthNotice` shows the result
  (`AuthNoticeController.showFreshBoxResult`). The screen latch `provisionedThisRun` is removed.
- `forgejo/domain/RepoOffer` (pure, unit-tested): install, update, blocked or no answer, from one
  password check in the box; "no answer" is never read as a refused password.
  `forgejo/presentation/`: `ForgejoReposViewModel` asks one time per screen, `ForgejoReposSection` shows
  the wait and the result in `ModuleDetailFragment`.

**Slice (K2GO-545): Share hotspot lifecycle (`hotspot`, `contentexchange`)**
The system keeps a Wi-Fi Direct group that nobody removes, also when the process that made it dies.

- `hotspot/domain/GroupRun` (pure JVM): the one owner of a group from the request to its removal.
  Android refuses to remove a group that still forms, so a refusal counts as "gone" only when Android
  shows no group. `WifiDirectHotspotManager` holds only the framework calls. Unit-tested.
- `hotspot/domain/LocalOnlyRun` (pure JVM): the same for the LocalOnlyHotspot. A stop before Android
  answers closes the hotspot when it comes up. It keeps each used reservation: on Android 9 the garbage
  collector closes an old one again, and that stops the hotspot that runs then. Unit-tested.
- `LocalHotspotManager.whenGroupGone`: a new start and "Turn off" wait for the removal.
- `hotspot/domain/LeftoverGroup` (pure JVM): the group is ours only when this phone owns it and it has
  the name that the app started last (`HotspotCredentialsStore.lastStarted`). Unit-tested.
- `hotspot/data/LeftoverGroupCleaner`: at app start, removes that group when no hotspot runs or starts
  (`LocalHotspotManager.isIdle`). It keeps no state.
- Share, Connect and Clone Send start on Wi-Fi when the phone is on a Wi-Fi network
  (`HotspotMode.initialFor`). A hotspot that the screen still holds stays on a return (`onEnter`).
- **Seams:** `IIABApplication` starts it; every exit of `ContentShareFragment`, also "Back to Library"
  on the checklist, ends the share (`ContentShareService.dismiss`).

**Slice (K2GO-686): one place for messages that ask for an action (`ui/notice`)**
A message that asks the user to do something always shows in the same card: directly under the QR code
of step 1, or under the main button on a screen with no code. A new message goes there, not above the code.

- `ui/notice/`: `ActionNotice` (up to two messages, a button for the first one) over
  `view_k2go_action_notice`; `NoticePlacement` (pure, unit-tested) keeps the start of the card in view
  (it hides the step circles, scrolls a little, or lets the card peek over a code that does not fit);
  `BottomFadeScrollView` fades the edge that cuts the card. `view_k2go_qr_section` already holds the card.
- The hotspot channel has one source: `LocalHotspotManager.State.frequencyMhz` (from the Wi-Fi Direct
  group; 0 when it is not known), read through `hiddenFromOnly24()`.
- `LocalHotspotManager.switchTo24Ghz` restarts the running group for its holders; the saved band stays.
  `hotspot/presentation/HotspotBandSwitch` asks first when a device can be joined.
- **Seams:** `ConnectFragment`, `CloneFragment` (Send page 1, Receive step 1), `ContentShareFragment` and
  `ContentReceiveStartFragment` (step 1).

**Slice (K2GO-689): help manual in the app language (`help`)**
English is the one source of the manual; each language is one `static/k2go-docs/l10n/<lang>.po`.

- `help/domain/`: `HelpLanguage` (the one pick rule: most specific tag first; manual names are the app codes of
  `applang/domain/LanguageCodes.appTag`; a Chinese tag with no script takes the script of its region),
  `HelpEntry.urlPath` (the one place that maps topic and language to a viewer path),
  `OpenHelpUseCase` (a translation that cannot be prepared opens English), `HelpManualSource` (port).
  Pure JVM, unit-tested.
- `help/data/`: `BundledHelpManuals` (lists `assets/help-l10n/<lang>.tar.xz`, extracts one language to
  `files/help-l10n/` with the bundled xz and tar, stamp = app install time) and `HelpPathHandler`
  (`/help/<lang>/<path>`: the translated file, else the English asset of the same path).
- `help/presentation/HelpViewerViewModel` + factory. **Seam:** `HelpViewerActivity` (the effective
  locale of the screen, not `AppLocaleController.currentTag()`, which is empty when the app follows
  the system).
- Build: `tools/docs/help_l10n.py` (stdlib; `generate` writes the committed `zh-Hant.po` with OpenCC) +
  Gradle `buildHelpL10n`; text fixes to the export in
  `static/k2go-docs/source-fixes.json`. Box: `iiab-android` deploy step + `languages.json`; the one
  box rule for a docs language is `static/site/js/docs-lang.js` (`k2goDocsLanguage(root)`), for every docs root.

**Slice (K2GO-693): language codes and generated app languages (`applang`)**
A phone language must not show English when the app has its text.

- `applang/domain/LanguageCodes` (pure JVM): the one table of code aliases (app, Kiwix catalog,
  help tooltips): `no`/`nb`/`nn`, `in`/`id`, `iw`/`he`, `ji`/`yi`. Unit-tested.
- `applang/data/OldLanguageCodeMigration`: a stored `no` becomes `nb`, a stored `sr` becomes `sr-Cyrl`
  (some phones complete a bare `sr` as Latin), at start (no flag).
- `tools/i18n/gen_locale_variants.py`: `values-b+sr+Latn`, `values-b+zh+Hant`, `values-nn`,
  `values-no` and `values-b+sr+Cyrl` are generated from `values-sr`, `values-zh-rCN` and `values-nb`; `validate_i18n.py`
  checks the sync on each PR. Doc: `controller/docs/LANGUAGE_ARCHITECTURE.md`.
- `redesign/KiwixCategories.Names`: the ZIM category names and descriptions in the app language.

**Slice (K2GO-693): boot sign text fit (`org.appdevforall.k2go.bootgate`)**
A translated word on the OPEN / CLOSED sign of the boot animation stays inside its board.

- `bootgate/domain/SignLabel` (pure JVM): the board of the boot animation (its width, outline,
  label size and tracking; `SignLabelTest` checks them against `library_animation.json`).
- `bootgate/presentation/SignLabelSize` measures both words and sets one smaller Lottie `TEXT_SIZE`
  when the wider word does not fit (`FitToOneLine.size`, down only). **Seam:** `LibraryActivity`.

**Slice (K2GO-690): spoken progress and small controls (`org.appdevforall.k2go.a11y`)**
TalkBack says how a long job goes, and each control has a name, a role and a 48 dp target.

- `a11y/domain/ProgressMilestones` (pure JVM): the one rule of what is spoken: a change of state, then
  25, 50 and 75 %, never each percent. A job at rest is silent the first time. Unit-tested.
- `a11y/presentation/ProgressSpeaker`: one hidden polite live region per window. A screen calls
  `report(view, job, name, state, percent, atRest)` at each redraw. Do not make a text or a bar that
  changes all the time a live region. An end that the screen did not announce before uses
  `atRest = false`. It is not `alpha` 0, and the first message waits for the window title.
  `forget` when a job leaves, `ended` when its last message must still be spoken. Messages wait while
  the window does not show. A screen that closes by itself waits for `waitMs`.
- `redesign/ProgressVoice`: the words of the content and module jobs that show on two screens.
- `CheckRow` (a row that is one check box) and `Fold` (expand and collapse). In a `RecyclerView` call
  them at each bind: a recycled row can lose them.

**Slice (K2GO-678): what is on the device, in Get more (`org.appdevforall.k2go.installed`)**
Get more marks the ZIM files that the box already has. The box is the one source: the app keeps no copy.

- `domain/`: `InstalledSet` (the files on the box; a failed read is "not known", never empty),
  `ZimPresence` (a file name = its line + its version date; on the device, a newer version on the
  device, or can be picked), `InstalledContentSource` (port). Pure JVM, unit-tested.
- `data/KiwixInstalledSource`: one read of dash-node `/kiwix/library` per screen show. No poll.
- `presentation/`: `InstalledZims` (the one writer is `refresh`; a screen draws its rows only when
  the answer of its own read is here, so a row never flips), `InstalledZimPicks` (a pick that is on
  the box now leaves the selection), `ZimPresenceText` (the same row text on all screens).
- dash-node 1.7.2: a ZIM download writes into `/library/zims/partial/` and moves into `content/`
  only when aria2 ends OK, so no reader (Kiwix, conex-core, the app) sees a half file
  (`sockets/kiwix.partials.ts`). `/kiwix/partials` lists them; `/kiwix/partials/delete` cancels the
  job and removes the file.
- Content Manager: the group "Incomplete downloads" (`ListManagedContentUseCase`). A delete goes
  through `IncompleteAwareDeleteSource`: it drops the app order of that file
  (`ZimProvisioner.dropOrdersFor`), then deletes through dash-node, never through conex-core.
- Kolibri (K2GO-679): `domain/ChannelPresence` (on the device, partly, absent, not known; the complete
  and partial rule stays in `kolibri/domain/InstalledChannel`) and `presentation/InstalledChannels` (the
  same one-read contract, through `InstalledChannelsSource`, the reader of the Confirm screen).
  **Seam:** `KolibriBrowseFragment` (a whole channel is checked, disabled and leaves the selection).
- **Seams:** `ZimLandingFragment`, `ZimCategoryFragment` (older versions as checked, disabled
  sub-rows), `ZimSearchList`, `ContentManagerFragment`.

**Slice (K2GO-682): dash-node first for a content update (`dependency`, `liveupdate`)**
A content update runs a script from the box clone, and a dash-node update refreshes that clone. A box
below the minimum of an update updates dash-node first, then the content, from one tap.

- `dependency/domain/DashNodeFirst` (pure JVM): the one rule "start now or update dash-node first", and
  what to do after that update. `DashNodeRequirement` holds the minimum per update key. Random passwords
  (`SecurePasswordsUseCase`) use the same rule. Unit-tested.
- `liveupdate/presentation/DashboardFirstWait`: app-scoped owner of the one content update that waits.
  It takes the end signal of `DashboardRebuildService`, reads the version again and starts the content
  update itself. In memory only: after a process death the next tap reads the version again.
- `DashboardRebuildService.lastPercent()` / `lastEtaSeconds()`: the one source of the progress numbers.
- **Seams:** `ContentUpdater.dashNodeRequirement()` (add-ons, build assets) and `ContentUpdaterView`
  (the card under the Update button, then step 1 and step 2).
- Stage and swap (K2GO-682 PR 2, ADR-K2GO-682-script-owns-the-swap): `mirror_addons.py` and
  `mirror_code_assets.py` own the stage `<served>.new` and the swap (`--swap`, `restore_served`). The
  role run (`--serve`) and the dash-node runners use the same swap. `ModuleWritePlaces` watches the stage.
- Size and log (K2GO-682 PR 3): `liveupdate/domain/UpdateSize` (the one rule for what shows before an
  update on a metered network) over `liveupdate/data/LiveUpdateBox` (`GET /<type>/size` from the read-only
  `--size-only` of the scripts, and the job log). One dash-node runner for the add-ons and the build
  assets (`sockets/mirror-job.ts`); phyphox keeps its runner. The size readers of all types are in
  `sockets/update-size.ts`. **Seam:** `ContentUpdaterView` (size card, "done of total", log panel,
  failure card with Retry).

**Slice (K2GO-668): phyphox card and "Update APK" (`org.appdevforall.k2go.phyphox`)**
The phyphox role serves the newest F-Droid APK and its source. The app installs it from Settings >
Module management (`runrole`) and updates the APK on a running box.

- `presentation/`: `PhyphoxDownloadService` (dash-node job `phyphox`, one item) and `PhyphoxUpdater`
  (the `ContentUpdater` for `ContentUpdaterView`), the same pattern as code-assets.
- Box: `files/fdroid.json` of the role is the one source of the F-Droid API and the mirrors; the
  dash-node runner (`sockets/phyphox.exec.ts`) runs the role's `fetch_phyphox.py`. ADR
  `controller/docs/ADR-phyphox-offline-distribution.md`, Amendment 1.
- **Seams:** `ModuleRegistry`, `ModuleCards`, `ModuleActions.INSTALLED`, `ModuleWritePlaces`, and the
  Home group "Code on the Go Kit" (`LibraryHomeFragment`, id `code-dev`).
- Docs (Amendment 2): `files/docs.json` pins the upstream docs commit and the package sha256;
  `tools/phyphox-docs/build_docs.py` builds it (job "Deps: mirror upstream to R2", input
  `phyphox_docs`); the role's `tasks/docs.yml` serves it at `/phyphox/docs/`, else the placeholder.
  K2GO-682 (Amendment 3): `fetch_phyphox.py` is the one installer of the package (`docs.json` also
  holds its download address); "Update phyphox" and `tasks/docs.yml` (`--docs-only`) run it.
  Amendment 5: the whole role lives in `static/phyphox` (IIAB role shape, like `static/conex-core`).
  Each K2Go role (in `static/` or the overlays, not tracked by IIAB) is a link from the IIAB tree to the
  clone, made by box fixup 06 (`06-own-roles.sh`) at each deploy and dash-node update; its install asks
  for dash-node 1.7.6 first (`DashNodeRequirement`).

**Legacy (NOT yet layered)**: the redesign retired the original god classes
`MainActivity` and `DeployFragment` (they no longer exist; DONE-slice seams above
that still name them are pre-redesign records). The current god-tier classes,
largest first, are:
- `install/presentation/InstallService` (~2.1k LOC): the install orchestrator and
  the worst offender, mixing proot/process control, networking, persistence, JSON
  and threading in one service.
- `redesign/SetupProgressActivity` (~1.6k LOC): the "finishing setup" screen; it
  fuses the progress UI with provisioning orchestration (server-up detection,
  install drain, Kolibri seeding, OperationDispatcher) and threading, and
  `implements ServerController.Host`.
- `redesign/CloneFragment` (~1.6k LOC): a single-screen UI god-fragment.
- Second tier: `redesign/LibraryActivity` (~1.2k), `TerminalController` (~1.0k),
  `redesign/FqrController` (~0.9k), `redesign/LibraryHomeFragment` (~0.85k),
  `redesign/SetupLibraryActivity` (~0.76k).
Shared debt across these: public/static cross-class state, hand-rolled
`HttpURLConnection` in several classes, and inline size formatting.

See `ROOTFS_SIZE_PILOT_ANALYSIS.md` (repo root) for the detailed change map and
live-size data behind the reference slice.

---

## Theming (colors) — mandatory for all UI

The app supports light and dark via `DayNight` (toggle in `MainActivity`), but most
screens historically hardcoded dark-tuned hex, so the light theme is broken wherever
that happens. We are migrating to one semantic colour-token system, screen by screen
(refactor-by-feature).

Rules for any new or migrated UI:

1. **No hardcoded colours.** No `#RRGGBB` in layouts and no `Color.parseColor("#…")`
   / `Color.WHITE` etc. in code. Reference a semantic token instead:
   `@color/<token>` in XML, `ContextCompat.getColor(ctx, R.color.<token>)` in code.
2. **Every token has a light value in `values/colors.xml` and a dark twin in
   `values-night/colors.xml`.** If you add a token, add both.
3. **Use the semantic families**: surfaces (`surface_background`, `surface_card`,
   `surface_section`), text (`text_primary`, `text_secondary`, `text_disabled`,
   `text_on_accent`), `accent`/`accent_muted`, status
   (`status_success/warning/danger/info`), `divider_line`, and data-viz
   (`chart_storage/ram/swap/os/maps/wiki/track`). Pick by role, not by look.
4. **Legitimately fixed colours stay fixed:** a QR must be black/white to scan, so
   `qr_foreground`/`qr_background` are mode-independent (no `-night` override).
5. **Verify both modes** on a device before merge.

Legacy tokens (`dash_*`, `white`, `black`, `section_*`, `btn_*`) are retired as screens
migrate. Reference migration: the Dashboard (`fragment_dashboard` + `DashboardFragment`).

---

## Tech-debt watch list (controller) — opportunistic targets

Evident debt noticed while building the pilot. Chip away at these **only when
you are already in the file** (boy-scout), and record progress in the design map:

- **God classes:** `install/presentation/InstallService` (~2.1k LOC, the worst:
  proot + networking + persistence + JSON + threading), `redesign/SetupProgressActivity`
  (~1.6k, UI + provisioning + server lifecycle), and `redesign/CloneFragment`
  (~1.6k, UI) mix UI, IO, process control and networking. The old
  `MainActivity` / `DeployFragment` were retired by the redesign. Extract cohesive
  slices into feature packages.
- **Shared mutable state:** public/`static` fields used as cross-class state
  (e.g. download flags). Prefer encapsulated state in a `ViewModel`.
- **Duplicated networking:** `HttpURLConnection` is still hand-rolled across ~27
  classes: `InstallationPlanner`, `Aria2Manager`, several `redesign/*` fragments
  (e.g. `LibraryHomeFragment`, `GetMoreHubFragment`, `ModuleHubFragment`), and the
  per-area `*/data/*Client` classes (Dashboard / Books / Kiwix / Maps / Kolibri /
  Catalog / Forgejo). Consolidate behind data sources / a small HTTP helper as
  features migrate.
- **Inline formatting:** byte/size strings are formatted ad hoc in several
  places. Route them through `util/ByteFormatter`.
- **Thin tests:** only pure static logic is covered. Every migrated slice must
  add JVM unit tests for its domain/use-case layer (no emulator needed).
- **Connectivity gating (DONE for the rootfs path):** `DeployFragment` now keeps a
  `hasInternet` flag (from `checkInternetAccess()`); when offline it skips the live
  fetch (use-case `attemptLive=false`) to avoid the timeout stall, disables the
  install button ("No connection"), and shows an "Estimated sizes (offline)"
  caption. Apply the same pattern to other live-network paths as they migrate.
