# Python wheels that PyPI does not have

PyPI has few wheels for 32-bit ARM. pip then compiles the package on the phone: the install of Calibre-Web
fails when a library is missing, or needs too long. These scripts make the missing wheels on a PC or in CI.

## Use

    tools/pip-wheels/run.sh calibre-web armv7l armv8l

It needs only Docker with ARM emulation (Docker Desktop has it). It builds in a Debian 13 container of the same
system as the box, then installs the set in a clean container with no compiler. The wheels are in `out/wheels/`.

- `build-list.txt`: what is built, for which systems. To add a package, change a set here or add one.
- `sets/<name>.txt`: a pip requirements file.
- `cross.txt`: Rust packages that are compiled on amd64 for 32-bit ARM (minutes, not hours).
- `scan-cp15.sh`: refuses a 32-bit wheel that hangs on a 64-bit kernel.
- `make-page.py`: writes the page that pip reads.

## Systems

| Box | Kernel | pip takes |
|---|---|---|
| 64-bit | 64-bit | `aarch64` (`arm64` in the list) |
| 32-bit | 32-bit | `armv7l` |
| 32-bit | 64-bit | `armv7l`; tested as `armv8l` in the list |

A phone with a 32-bit kernel refuses an `armv8l` wheel, so none is made. In the third case Python sees the
machine `aarch64`: a package can then ask for more (hf-xet), so it has its own test.

## Publish

The workflow "Deps: build pip wheels" runs each week and by hand (`publish`, from main). It adds the new wheels to
`https://k2go-download.appdevforall.org/pip/` and then writes the page `index.html`. A published wheel never changes
and is never deleted. R2 does not serve a page for a folder, so the box reads this one page with `find-links` in
`/etc/pip.conf` (a new box: `iiab-android`; an installed box: `tools/box-fixups/04-pip-wheels.sh`). When the page
cannot be read, pip continues with PyPI.

A new version on PyPI is not a problem by itself: `/etc/pip.conf` has `prefer-binary`, so each pip of the box (also
the one of pipx) keeps our wheel while the requirements allow its version. When they do not, the next run makes the
new one.
