#!/usr/bin/env bash
# =============================================================================
# runner-aarch32-probe.sh: can this arm64 host run 32-bit ARM (AArch32) code
# natively? An answer in seconds, before a job spends an hour on a 32-bit step.
#
# The GitHub arm64 runner fleet has two node types: some CPUs run AArch32 at
# EL0, some are 64-bit only. A 32-bit build or test on a 64-bit-only node fails
# late, or runs under QEMU, which is not a proven path for our binaries.
#
# Two independent signals; they must agree:
#   personality  `setarch linux32 true`: the arm64 kernel refuses PER_LINUX32
#                (EINVAL) when the CPU has no 32-bit EL0 (arch/arm64/kernel/sys.c).
#   exec         a 96-byte static ARM ELF that only calls exit(42). With no
#                32-bit EL0 the kernel refuses it (ENOEXEC, shell rc 126).
# A binfmt_misc entry for ARM ELF (for example QEMU from docker/setup-qemu-action)
# takes the exec before the native loader, so the probe turns such entries off
# while it runs and turns them on again at exit (a SIGKILL leaves them off).
# Run it before any QEMU setup when you can.
#
# Usage: runner-aarch32-probe.sh [--require] [--out <file>]
#   --require   exit 1 when the node cannot run AArch32 (use it as a gate).
#               Only with --require does the probe write an error annotation.
#   --out FILE  also write the key=value lines to FILE.
# Output: key=value lines on stdout; "aarch32=yes|no|unknown", "reason" and
# "node" (runner, CPU, VM size, for messages) go to $GITHUB_OUTPUT and a table
# to $GITHUB_STEP_SUMMARY when they are set.
# Exit: 0 = yes (or no without --require), 1 = no with --require,
#       2 = the signals disagree or the probe did not work (never trust it).
# Copyright (c) 2026 AppDevForAll.
# =============================================================================
set -u

REQUIRE=0; OUT=""
while [ $# -gt 0 ]; do
  case "$1" in
    --require) REQUIRE=1; shift ;;
    --out)     OUT="$2"; shift 2 ;;
    -h|--help) grep '^#' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown arg: $1" >&2; exit 2 ;;
  esac
done

LINES=()
put() { LINES+=("$1=$2"); printf '%s=%s\n' "$1" "$2"; }
val() { local l; for l in "${LINES[@]}"; do [ "${l%%=*}" = "$1" ] && { printf '%s' "${l#*=}"; return; }; done; }
na() { local v; v="$(val "$1")"; printf '%s' "${v:-unknown}"; }
first() { grep -m1 -i "^$1[[:space:]]*:" "$2" 2>/dev/null | sed 's/^[^:]*:[[:space:]]*//'; }
SUDO=""; [ "$(id -u)" -ne 0 ] && command -v sudo >/dev/null 2>&1 && SUDO="sudo -n"

# --- Node facts (to map the node types of the fleet) ------------------------
put host_arch "$(uname -m)"
put kernel "$(uname -r)"
put cpu_implementer "$(first 'CPU implementer' /proc/cpuinfo)"
put cpu_part "$(first 'CPU part' /proc/cpuinfo)"
put cpu_variant "$(first 'CPU variant' /proc/cpuinfo)"
# A node can mix CPU types; aarch32_el0 lists the CPUs with 32-bit EL0 when the
# kernel allows mixed CPUs (it is absent otherwise).
put cpu_parts_all "$(grep -i '^CPU part' /proc/cpuinfo 2>/dev/null | sed 's/.*:[[:space:]]*//' | sort | uniq -c | tr -s ' ' | tr '\n' ',' | sed 's/^ //; s/,$//')"
put sysfs_aarch32_el0 "$(cat /sys/devices/system/cpu/aarch32_el0 2>/dev/null || echo absent)"
put cpus "$(nproc 2>/dev/null)"
put lscpu_model "$(LC_ALL=C lscpu 2>/dev/null | sed -n 's/^Model name:[[:space:]]*//p' | head -1)"
# On aarch64, lscpu gets "32-bit" from the same personality call as signal 1.
put lscpu_op_modes "$(LC_ALL=C lscpu 2>/dev/null | sed -n 's/^CPU op-mode(s):[[:space:]]*//p' | head -1)"
# The 64-bit hwcaps; the compat (32-bit) hwcaps show only to a 32-bit reader.
put auxv_hwcap "$(LD_SHOW_AUXV=1 /bin/true 2>/dev/null | sed -n 's/^AT_HWCAP:[[:space:]]*\(0x\)\{0,1\}/0x/p')"
put auxv_hwcap2 "$(LD_SHOW_AUXV=1 /bin/true 2>/dev/null | sed -n 's/^AT_HWCAP2:[[:space:]]*//p')"
put cpu_features "$(first 'Features' /proc/cpuinfo)"
put runner_name "${RUNNER_NAME:-}"
put image "${ImageOS:-}/${ImageVersion:-}"
put vm_size "$(curl -s -m 2 -H Metadata:true 'http://169.254.169.254/metadata/instance/compute/vmSize?api-version=2021-02-01&format=text' 2>/dev/null || true)"

finish() {
  # $1 = verdict (yes|no|unknown), $2 = reason
  put aarch32 "$1"; put reason "$2"
  [ -n "$OUT" ] && printf '%s\n' "${LINES[@]}" > "$OUT"
  if [ -n "${GITHUB_OUTPUT:-}" ]; then
    { echo "aarch32=$1"; echo "reason=$2"
      echo "node=runner ${RUNNER_NAME:-unknown}, CPU $(na lscpu_model) (part $(na cpu_part)), VM $(na vm_size)"
    } >> "$GITHUB_OUTPUT"
  fi
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "### AArch32 probe: $1"; echo; echo "| key | value |"; echo "|---|---|"
      for l in "${LINES[@]}"; do echo "| ${l%%=*} | ${l#*=} |"; done; } >> "$GITHUB_STEP_SUMMARY"
  fi
  case "$1" in
    yes) exit 0 ;;
    no)  if [ "$REQUIRE" -eq 1 ]; then
           echo "::error title=RUNNER NOT CAPABLE (not a code failure)::RUNNER NOT CAPABLE: this runner cannot run 32-bit ARM (AArch32) programs. Runner: ${RUNNER_NAME:-unknown}, CPU: implementer $(first 'CPU implementer' /proc/cpuinfo) part $(first 'CPU part' /proc/cpuinfo), $(LC_ALL=C lscpu 2>/dev/null | sed -n 's/^Model name:[[:space:]]*//p' | head -1). Signals: personality=${SIG_PERS:-n/a} (${PERS_ERR:-ok}); exec=${SIG_EXEC:-n/a} (rc ${RC:-n/a}${EXEC_SIG:+, $EXEC_SIG}). The 32-bit tests will fail on this runner, so the job stops now. This is NOT a failure of the code or of the binaries. Re-run the job (Re-run failed jobs) to get another runner." >&2
           exit 1
         fi; exit 0 ;;
    # Without --require the caller gives the message (the Bins smoke try has its own annotation).
    *)   if [ "$REQUIRE" -eq 1 ]; then echo "::error title=AArch32 probe failed::$2" >&2
         else echo "AArch32 probe: no verdict: $2" >&2; fi
         exit 2 ;;
  esac
}

case "$(uname -m)" in
  aarch64|arm64) ;;
  armv7l|armv8l) finish yes "the host itself is 32-bit ARM" ;;
  *)             finish unknown "the host is not ARM: wrong runner label (a re-run does not help)" ;;
esac

# --- Signal 1: personality(PER_LINUX32) -------------------------------------
if command -v setarch >/dev/null 2>&1; then
  PERS_ERR="$(setarch linux32 true 2>&1)"
  if [ $? -eq 0 ]; then SIG_PERS=yes; PERS_ERR=""; else SIG_PERS=no; fi
else
  SIG_PERS=unknown; PERS_ERR="no setarch"
fi
put signal_personality "$SIG_PERS"
put personality_raw "$(printf '%s' "${PERS_ERR:-ok}" | tr '\n' ' ' | cut -c1-120)"

# --- binfmt_misc entries that catch ARM ELF ---------------------------------
# Magic of a 32-bit LE ELF: "7f454c4601" and e_machine 0x28 (EM_ARM) at byte 18.
# Entries can be active also when this mount namespace does not show them, so
# an unreadable binfmt_misc gives no verdict (never a false "yes").
BM=/proc/sys/fs/binfmt_misc; OFF=(); MOUNTED=0
restore_binfmt() {
  local e; for e in "${OFF[@]}"; do echo 1 | $SUDO tee "$e" >/dev/null 2>&1; done
  [ "$MOUNTED" -eq 1 ] && $SUDO umount "$BM" 2>/dev/null; return 0
}
trap restore_binfmt EXIT
if [ ! -f "$BM/status" ]; then
  $SUDO mount -t binfmt_misc binfmt_misc "$BM" 2>/dev/null && MOUNTED=1
  [ -f "$BM/status" ] || finish unknown "cannot read $BM (a QEMU entry can hide the native result)"
fi
ARM_ENTRIES=""
for e in "$BM"/*; do
  [ -f "$e" ] || continue
  case "$(basename "$e")" in register|status) continue ;; esac
  magic="$(sed -n 's/^magic //p' "$e" 2>/dev/null)"
  case "$magic" in 7f454c4601*) ;; *) continue ;; esac
  [ "${magic:36:4}" = "2800" ] || continue
  ARM_ENTRIES="${ARM_ENTRIES:+$ARM_ENTRIES,}$(basename "$e")($(head -1 "$e"))"
  if [ "$(head -1 "$e")" = "enabled" ]; then
    echo 0 | $SUDO tee "$e" >/dev/null 2>&1 || finish unknown "cannot turn off the binfmt entry $e (need root)"
    OFF+=("$e")
  fi
done
put binfmt_arm_entries "${ARM_ENTRIES:-none}"

# --- Signal 2: exec a static ARM ELF that calls exit(42) --------------------
# ELF32 LE, EM_ARM, EABI5, one PT_LOAD at 0x10000, entry 0x10054 (A32 code):
#   mov r0, #42 ; mov r7, #1 (sys_exit) ; svc #0
WORK="$(mktemp -d)"; trap 'restore_binfmt; rm -rf "$WORK"' EXIT
P="$WORK/exit42-armv7"
printf '\x7fELF\x01\x01\x01\x00\x00\x00\x00\x00\x00\x00\x00\x00''\x02\x00\x28\x00\x01\x00\x00\x00\x54\x00\x01\x00\x34\x00\x00\x00''\x00\x00\x00\x00\x00\x00\x00\x05\x34\x00\x20\x00\x01\x00\x28\x00''\x00\x00\x00\x00''\x01\x00\x00\x00\x00\x00\x00\x00\x00\x00\x01\x00\x00\x00\x01\x00''\x60\x00\x00\x00\x60\x00\x00\x00\x05\x00\x00\x00\x00\x00\x01\x00''\x2a\x00\xa0\xe3\x01\x70\xa0\xe3\x00\x00\x00\xef' > "$P"
chmod +x "$P"
[ "$(wc -c < "$P")" -eq 96 ] || finish unknown "the probe binary is not 96 bytes"
ERR="$("$P" 2>&1)"; RC=$?
EXEC_SIG=""; [ "$RC" -gt 128 ] && EXEC_SIG="SIG$(kill -l $((RC - 128)) 2>/dev/null)"
put exec_rc "$RC"
put exec_signal "${EXEC_SIG:-none}"
put exec_raw "$(printf '%s' "${ERR:-no output}" | tr '\n' ' ' | sed "s#$WORK/##" | cut -c1-120)"
if   [ "$RC" -eq 42 ]; then SIG_EXEC=yes
elif [ "$RC" -eq 126 ] && printf '%s' "$ERR" | grep -qiE 'exec format error|cannot execute binary'; then SIG_EXEC=no
else SIG_EXEC=unknown
fi
put signal_exec "$SIG_EXEC"

# --- Verdict -----------------------------------------------------------------
if [ "$SIG_EXEC" = yes ] && [ "$SIG_PERS" = yes ]; then
  finish yes "the CPU runs AArch32 at EL0 (personality=$SIG_PERS, exec rc 42)"
elif [ "$SIG_EXEC" = no ] && [ "$SIG_PERS" = no ]; then
  finish no "64-bit-only CPU (personality=$SIG_PERS, exec ENOEXEC)"
else
  finish unknown "the signals disagree or failed (personality=$SIG_PERS, exec=$SIG_EXEC rc $RC)"
fi
