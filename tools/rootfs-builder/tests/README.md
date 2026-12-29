# Pre-build tests (K2GO-567)

Fast, native tests that run BEFORE the rootfs bake (no proot, no root), with our
upstream patches applied. If they fail, the bake must not run. The workflow is
`.github/workflows/rootfs-1-prebuild-tests.yml`.

Layout: one directory per area/feature, so files never mix. Each test owns its
directory and fixtures.

    tests/
      maps/fqr/          - maps Full Quality Region (FQR) contract (K2GO-566)
      kiwix/arch/        - kiwix-tools build follows the userland arch (32-bit libraries)
      kiwix/old-engine/  - the pages of the real kiwix-tools release need no new part of import.meta (K2GO-659)
      kiwix/library-check/ - the service start makes an unreadable library again: the box fixup on the real service and kiwix-manage (K2GO-685)
      calibre-web/arm32/ - the 32-bit tasks fit the real Calibre-Web role, by the carry patch and by the box fixup (K2GO-692)
      dash-node/supervisor/ - `pdsm stop` ends dash-node after an update: the update script and the box fixup on the real service (K2GO-692)
      kiwix/downloads/   - (future) Kiwix binary download + R2 rescue
      kolibri/job-poll/  - the job poll box fixup on the real Kolibri package of the bake (K2GO-651)
      pip/wheels/        - pip of a new and of an installed box reads the published page of wheels (K2GO-692)
      privacy/nginx-log/ - unit tests of nginx_log_privacy.py, the access log check (K2GO-626)
      kernel/min-kernel/ - unit tests of min_kernel_scan.py, the minimum kernel check (K2GO-613)
      kit/content/       - unit tests of kit_content_check.py, the smoke check of the developer kit (K2GO-657)
      kit/mirror/        - unit tests of the add-ons and build-assets mirrors (K2GO-657)
      kit/upstream/      - what the kit publishers serve today can be mirrored and shown (K2GO-657)
      kit/phyphox/       - unit tests of fetch_phyphox.py, the updater of the phyphox role (K2GO-668)

Conventions:

- A test file is `test_*.py` (run by `run-contract-tests.sh`), or a dash-node unit
  test under `static/dashboard` (run by `npm test`).
- A CONTRACT test checks the REAL upstream artifact (the version the bake uses),
  not a frozen fixture, so upstream drift is caught. It reads the artifact from an
  env var (for example `TILE_EXTRACT_PY`) and SKIPS when the var is unset, so it is
  safe to run anywhere; the pre-build workflow sets the var before it runs.
- Keep tests native: pure Python stdlib or `npm`. No proot, no root, no network
  unless the test owns a cheap, pinned fetch. Exception: `kit/upstream/` reads the
  live sites, because their current content is what the bake takes. It needs Chrome.

# Post-build smoke test (K2GO-542)

`../smoke-rootfs.sh` runs AFTER the build, inside `build-iiab-rootfs.sh`, on the
packed tarball. It extracts a throwaway copy at another path, starts the box as the
app does (`pdsm start`), probes each service in `usr/local/pdsm/services-enabled`,
runs `pdsm stop`, and checks that no service process is left. A failed probe fails
the build, so the bake publishes nothing. About 1 minute for each node.

Probes: the identity step of the first start, nginx (front page, and an access log
line with no client address, User-Agent or X-Forwarded-For, K2GO-626), dash-node (`/system/version`,
`tools/dashboard-smoketest.sh`, `POST /maps/estimate`), the seeded admin accounts
through dash-node (Kolibri, Calibre-Web, Forgejo), conex-core, Kolibri, Calibre-Web,
Forgejo and Kiwix (at least one book, K2GO-685, and `../kiwix_old_engine_check.py`, which confirms on the image what
`kiwix/old-engine/` checks before the bake, K2GO-659).

Developer kit content (K2GO-657): `../kit_content_check.py` reads over HTTP what the
image serves at `/code/`, `/code-addons/`, `/code-assets/` and `/phyphox/`: the page, the catalog
that the page loads, and each file that the catalog names, with its size and checksum.
It checks the parts that the tier promises (the list is in `smoke-rootfs.sh`: a tier
that gets or loses a part needs a change there) and every other part that the image
has. A missing, empty or incomplete part fails the build. It does not run the
JavaScript of the pages; `kit/upstream/` does that before the bake.

PHP is not tested. No K2Go service uses PHP, and PHP (php-fpm) must stay disabled.
Do not enable PHP for a test.

The armeabi-v7a node is an arm64 runner that runs the 32-bit rootfs. This is the
limit of the 32-bit smoke test.
