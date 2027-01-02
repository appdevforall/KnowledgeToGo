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
