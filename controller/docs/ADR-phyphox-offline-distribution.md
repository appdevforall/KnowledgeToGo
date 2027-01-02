# ADR: phyphox, served offline from F-Droid

Status: Accepted
Ticket: K2GO-668
Date: 2026-12-24

## Context

phyphox (`de.rwth_aachen.phyphox`, made by RWTH Aachen University, GPL-3.0) uses the sensors of a
phone for experiments. Code on the Go developers can use it to see what the sensors of a phone
report. The box must hand out the app to phones on its network with no internet, on a page that
says what phyphox is and how to use it.

Facts (checked 2026-12-23):

- The phyphox releases on GitHub have no APK. Google Play gives no public download URL.
- F-Droid builds phyphox from its source code and signs each file (the APK, the source tarball)
  with the F-Droid GnuPG key. The F-Droid build is signed with the F-Droid key, so it cannot update
  a Play install, and a Play build cannot update it.
- F-Droid publishes a list of about 20 HTTPS mirrors. A mirror can be behind the main repository:
  on 2026-12-23 one mirror answered 404 for the newest APK.

## Decision

Add an overlay role `phyphox` (`tools/upstream-patches/overlays/roles/phyphox/`), run by
`iiab-android` after the main install on every tier, like `code_assets`.

1. **Source: the F-Droid mirrors, no copy of our own.** `files/fetch_phyphox.py` asks the F-Droid
   API for the newest version, then downloads each file from the first mirror that has it. It
   checks every file against its F-Droid signature with `gpgv` and the F-Droid key in the role
   (`files/fdroid-signing-key.asc`, fingerprint 37D2 C987 89D8 3119 4839 4E3E 41E7 044E 1DBA 2E89).
   A mirror that is down, behind or wrong costs one try; it cannot put a changed file in the box.
2. **One updater.** The role runs the same script at install and at `runrole --reinstall phyphox`.
   dash-node will run it on a live box with no Ansible (the Update action, second PR). It downloads
   only when F-Droid has a newer version, builds the new folder next to the served one and swaps
   it in, so a failure leaves the served files as they were.
3. **One source for the version.** The script writes `files/version.json` (version, file names,
   sizes, sha256). The page reads it, so an update changes no page file. The bake check
   (`kit_content_check.py`) reads it too.
4. **GPL source.** The box also serves the F-Droid source tarball of the same version, so a person
   who gets the APK from the box can get its source from the box.
5. **Page.** Static Markdown in the 34 languages of the box home page, shown by `marked` (the shape
   of the Code on the Go page). Our own drawing, not the phyphox logo (a registered trademark).
   The page names F-Droid as the source and says to uninstall a Play copy first.
6. **Lifecycle.** The task files follow the phase contract of the IIAB role lifecycle (validate,
   install, configure, enable-or-disable, state, uninstall). The shared runner is not on the IIAB
   master that the bake installs yet, so `tasks/main.yml` runs the phases in its order. When the
   runner is on master, `main.yml` becomes the one include line.
7. **Documentation page.** `/phyphox/docs/` (`phyphox_docs_path`) is its own folder. Today it is
   a placeholder page in English that links to the online documentation (phyphox.org/docs). A
   documentation site replaces this folder later, with no change to the main page.

## Not in this decision

- The content of the documentation page: Amendment 2.
- The app card and the Update action: Amendment 1.

## Consequences

- About 20 MB on every tier. The bake needs the F-Droid API and one mirror.
- A new phyphox version reaches a box at the next bake or update, with no change in this repo.
- If F-Droid changes its signing key, the signature check fails closed: the box keeps the old
  version until the key in the role changes.

## Amendment 1: the app card and "Update APK" (K2GO-668, second PR)

Status: Accepted.

1. **One source for F-Droid.** `files/fdroid.json` holds the API URL and the mirror list.
   `fetch_phyphox.py --config` reads it in the role and in the update job. The role variables
   `phyphox_fdroid_api` and `phyphox_fdroid_mirrors` are removed.
2. **Card.** Settings > Module management shows a phyphox card. Install runs the role with
   `runrole`, as for every module. The icon is a generic Material glyph, not the phyphox logo.
3. **Update APK.** On a box where phyphox is installed, the card has the action "Update APK". It
   starts the dash-node job `phyphox` (dash-node 1.7.4), which runs `fetch_phyphox.py` of the role
   with the box running: no box stop and no full role run. The job shows progress (each file is
   an equal part) and supports pause, resume, cancel and retry. Pause and cancel stop the script;
   the served version comes back from `files.old` when the script stopped during the swap.
4. **Home.** The group tile "Code on the Go Dev" becomes "Code on the Go Kit". phyphox is its
   fourth member. The group id `code-dev` does not change.

Known limits:

- On a dash-node older than 1.7.4, "Update phyphox" updates dash-node first, then phyphox, from
  one tap (`DashNodeRequirement`, the K2GO-682 rule). The card install does not need dash-node.
- A box baked before the phyphox role cannot install it from the card (the role is not in the
  box), the same as the other roles that the repo adds to IIAB (code_addons, code_assets).

## Amendment 2: questions and the offline technical documentation (K2GO-668, third PR)

Status: Accepted.

1. **Frequently asked questions.** The page has a "Frequently asked questions" part under the download: eight folding questions
   (`<details>`) in each page language, and a link to phyphox.org/faq for more. The text is our
   own; it is part of `content/<lang>.md`.
2. **Documentation.** `/phyphox/docs/` serves the phyphox technical documentation (the experiment
   file format and the remote-interface API), as upstream publishes it: the upstream MkDocs site,
   in English, with no page changed or added. It loads nothing from another host.
3. **One pin.** `files/docs.json` names the upstream commit, the package file and its sha256.
   `tools/phyphox-docs/build_docs.py` builds that commit with its own pinned requirements and
   `mkdocs build --strict`, and packs the site, the license texts and a build record
   (`BUILD.json`) with fixed names, order and times: the same pin gives the same bytes. The job
   "Deps: mirror upstream to R2" (input `phyphox_docs`) builds the package, checks it against the
   pin, and copies it to R2 once.
4. **Role.** `tasks/docs.yml` (configure phase) downloads the package only when the box does not
   serve the pinned commit, checks the sha256, and swaps the folder. With no package (an empty
   sha256 in the pin) or a failed download, the box keeps what it serves, else the placeholder
   page. A new pin reaches a box at the next bake or role run.

## Amendment 3: "Update phyphox" also updates the documentation (K2GO-682, PR 4)

Status: Accepted.

1. **One installer.** `files/fetch_phyphox.py` installs the documentation package too
   (`--docs-pin`, `--docs-dest`). `tasks/docs.yml` runs it with `--docs-only`; the dash-node job
   "phyphox" runs it with the APK. Item 4 of Amendment 2 does not change what the box gets, only
   which code does it.
2. **One pin.** `files/docs.json` also holds the download address of the package (`base`), so the
   role and dash-node read the same file. The role variable `phyphox_docs_base` is removed.
3. **One button.** "Update phyphox" downloads what the box does not serve: the newest APK, the
   pinned documentation, or both. The size before an update on mobile data and the bytes line
   count both. A failed documentation download keeps the page that the box serves (exit 3).
4. A new pin reaches a box at the next dash-node update and "Update phyphox", or at the next bake
   or role run.

Known limits:

- The build runs on Linux. A Python with zlib-ng (for example the Windows build) fails one
  upstream fixture check.

## Amendment 4: Standard and Full only (K2GO-668)

Status: Accepted.

1. **Tiers.** The bake enables the role on Standard and Full, not on Basic. Basic keeps the
   readers and Code on the Go. Standard already has the light parts of the developer kit (Forgejo,
   the add-ons gallery), and phyphox is lighter than each of them and runs no service. This
   replaces "on every tier" in the Decision and in the Consequences.
2. **Size.** About 34 MB on the box: the APK, its source tarball and the documentation. This
   replaces "About 20 MB" in the Consequences. The app card shows "~34 MB".
3. A Basic box can still install phyphox from its card in Settings > Module management. That
   needs internet (F-Droid and the documentation package).

## Amendment 5: the install asks for dash-node first, and the role runs from the clone (K2GO-668)

Status: Accepted (the maintainer, 2027-01-02).

Context: a Full box from the image of 2026-12-18 (dash-node 1.6.12) cannot install phyphox from its
card: `runrole phyphox` stops with "The role 'phyphox' was not found". The role is in the K2Go clone,
but the bake copies the roles of the clone into the IIAB tree one time, and `runrole` reads the IIAB
tree. A dash-node update brings the clone up to date, not that copy. This amendment replaces "The
card install does not need dash-node" and the known limit "A box baked before the phyphox role
cannot install it from the card" of Amendment 1.

Decision:

1. The whole phyphox role (tasks, defaults, templates, files) lives in `static/phyphox`, like
   dash-node (`static/dashboard`) and conex-core (`static/conex-core`). It has the IIAB role shape,
   so upstream can take it as it is; until then it stays complete in `static/`. It is not an
   overlay, and the overlay applier does not copy it.
2. Each role that K2Go adds to IIAB is a link from `/opt/iiab/iiab/roles/<role>` to its folder in
   the clone. A K2Go role is a folder of `static/` or of `tools/upstream-patches/overlays/roles/`
   with `tasks/main.yml` that the IIAB git checkout does not track (today phyphox in `static/`;
   code_addons, code_assets and conex_core in the overlays). Box fixup 06
   (`tools/box-fixups/06-own-roles.sh`, ADR-K2GO-651) makes the links at each deploy and at each
   dash-node update. The bake runs it before `runrole phyphox`. One source: the clone.
   This change has no dash-node version bump, by decision of the maintainer (an exception to point
   6 of ADR-K2GO-651): the released boxes have dash-node 1.6.12, and version 1.7.6 was on main
   for less than two hours before this change. A box that updates to 1.7.6 gets the fixup.
3. The install of such a role asks for dash-node 1.7.6 first (`DashNodeRequirement`: phyphox,
   code_addons, code_assets). On an older box one tap does both steps, as for a content update
   (K2GO-682): "Update dashboard" in the `DashNodeGate` question starts the dash-node update, and
   the install waits for it in `DashboardFirstWait`, the one owner of a job that waits for
   dash-node. The user answers the install questions ("Install now?", because the server pauses,
   and the mobile data cost) before the update, so at the end the install starts with no second
   question (the cost is asked again only when the phone moved to mobile data during the update).
   The module screen and the install screen show the progress of the update under the message that
   the install waits. When the module screens are not in front, a message says that the next tap
   installs. The same applies to every module with a dash-node minimum (Forgejo too), and
   to Retry: the retry starts only on the module screens or the install screen, and the install
   screen shows it. On another screen (the user can read or watch content) it does not stop the
   server: a message says that the next tap installs.
4. A new K2Go role needs no new box step: its folder in the clone is enough. Its card adds its key
   to the install minimum.
5. The dash-node update that a module or a feature asks for also refreshes the home page of the box
   (`site: true`, the same as the default of the manual update), from the clone that the update
   fetched. An old box serves the page of its bake, so without it the phyphox card of the page that
   Connect shares does not show.

Known limits:

- A box that is already on dash-node 1.7.6 with the page of an older bake gets no update offer, so
  its page gets the card only from a manual dashboard update with "Update the website".
- The wait is in memory only. After a process death during the dashboard update, the next tap on
  Install starts the install (the box is then new enough).
- When the role run fails, the card says "Couldn't install" with no cause.
