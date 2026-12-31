# Python wheels: a store so a phone never compiles on-device (K2GO-698)

A phone must never compile a Python wheel on-device: compiling is slow and the install of Calibre-Web fails
when a library is missing or needs too long, above all on 32-bit ARM, where PyPI has few wheels. These scripts
build a store of wheels on a PC or in CI: for every package the box installs, a wheel for every supported arch
(armv7l, which also serves a 32-bit userland on a 64-bit kernel, and aarch64; pure packages need one). What a
public index does not provide for an arch, we compile. PyPI stays the box's default index (the first choice);
our store is only the `find-links` fallback that avoids on-device compilation (it replaces the old
iiab.switnet.org index). A package PyPI already serves on both arches is not a gap, so a handful that carry the
CP15 barrier in a prebuilt bundled binary (see `cp15-exceptions.txt`) are left to PyPI, not published here.

## Use

    tools/pip-wheels/run.sh calibre-web armv7l armv8l

It needs only Docker with ARM emulation (Docker Desktop has it). It builds in a Debian 13 container of the same
system as the box, then installs the set in a clean container with no compiler. The wheels are in `out/wheels/`.

- `build-list.txt`: what is built, for which systems. To add a package, change a set here or add one.
- `sets/<name>.txt`: a pip requirements file.
- `cross.txt`: Rust packages that are compiled on amd64 for 32-bit ARM (minutes, not hours).
- `scan-cp15.sh`: finds a 32-bit wheel that hangs on a 64-bit kernel (the CP15 barrier).
- `cp15-exceptions.txt`: packages whose 32-bit wheel has that barrier in a bundled binary we cannot
  rebuild; PyPI serves them, so they are not published here. Any other such wheel fails the build.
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
`/etc/pip.conf` (a new box: `iiab-android`; an installed box: `tools/box-fixups/04-pip-wheels.sh`). That config
keeps PyPI as the default index and adds this page as `find-links`; it no longer uses iiab.switnet.org. When the
page cannot be read, pip continues with PyPI.

A new version on PyPI is not a problem by itself: `/etc/pip.conf` has `prefer-binary`, so each pip of the box (also
the one of pipx) keeps our wheel while the requirements allow its version. When they do not, the next run makes the
new one.
