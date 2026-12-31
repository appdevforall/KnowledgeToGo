#!/bin/bash
# test-set.sh <set> <system>: runs in a clean Debian 13 with no compiler (run.sh). The set must
# install with wheels only (no compiler) from PyPI plus our store, which proves a phone never compiles
# on-device (PyPI is the default index; our store is the fallback). Each compiled module we built loads.
set -euo pipefail
name="$1"; system="$2"; log="/out/log/test-$1-$2.log"
apt-get update -qq
apt-get install -y -qq --no-install-recommends python3-venv ca-certificates libffi8 libyaml-0-2 libstdc++6 libicu76 libpq5 >/dev/null 2>&1
if command -v gcc >/dev/null; then echo "a compiler is here: the test is not valid"; exit 1; fi
python3 -m venv /v
if [ "$system" = armv8l ]; then
  # In the box of a 64-bit phone, a 32-bit Python sees the machine "aarch64" (measured, K2GO-692)
  site="$(/v/bin/python -c 'import sysconfig; print(sysconfig.get_path("purelib"))')"
  echo "import os; os.uname = lambda r=os.uname(): os.uname_result((*r[:4], 'aarch64'))" > "$site/machine.pth"
fi
echo "Python sees: $(/v/bin/python -c 'import platform, struct; print(platform.machine(), struct.calcsize("P") * 8, "bits")')"
start=$(date +%s); rc=0
/v/bin/pip install --isolated --no-cache-dir --prefer-binary --only-binary :all: --find-links /out/wheels ${PAGE:+--find-links "$PAGE"} \
  -r "/t/sets/$name.txt" > "$log" 2>&1 || rc=$?
if [ "$rc" != 0 ]; then grep -E "^ERROR" "$log" | head -5; echo "FAILED: $log"; exit "$rc"; fi
/v/bin/pip check
/v/bin/python - <<'P'
# Load each compiled module of the packages that have a wheel in /out/wheels
import ctypes, glob, importlib.util, importlib.metadata as m, os, re, struct, sys
norm = lambda n: re.sub(r"[-_.]+", "-", n).lower()
def elf_machine(path):   # the ELF e_machine of a file, or None when it is not an ELF we can read
    try:
        with open(path, "rb") as fh: head = fh.read(20)
    except OSError: return None
    return struct.unpack_from("<H", head, 18)[0] if head[:4] == b"\x7fELF" else None
ref = importlib.util.find_spec("_ctypes")   # a native extension of THIS interpreter: our own arch
self_mach = elf_machine(ref.origin) if ref and ref.origin else None
ours = {norm(os.path.basename(w).split("-")[0]) for w in glob.glob("/out/wheels/*.whl")}
loaded, bad = 0, 0
if importlib.util.find_spec("psycopg"): import psycopg   # psycopg_c loads only after it
for d in m.distributions():
    if norm(d.metadata["Name"]) not in ours: continue
    for f in d.files or []:
        if not str(f).endswith(".so") or "tests" in f.parts: continue
        mach = elf_machine(str(f.locate()))
        if self_mach and mach and mach != self_mach: continue   # a bundled other-arch helper (e.g. debugpy's attach_linux_amd64.so)
        mod = str(f)[:-3].split(".cpython-")[0].split(".abi3")[0].replace("/", ".")
        try:
            try: importlib.import_module(mod)
            except ImportError as e:   # a plain C library, not a Python module (pycryptodomex)
                if "module export function" not in str(e): raise
                ctypes.CDLL(str(f.locate()))
            loaded += 1
        except Exception as e: bad += 1; print("does not load:", mod, repr(e))
print(loaded, "compiled modules load,", bad, "do not")
sys.exit(bad > 0)
P
echo "PASS: $name on $system, $(( $(date +%s) - start )) s"
