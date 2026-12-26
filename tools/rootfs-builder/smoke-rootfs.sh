#!/usr/bin/env bash
# =============================================================================
# smoke-rootfs.sh : K2GO-542. Smoke test of a PACKED rootfs tarball, after the bake.
# Author    : AppDevForAll
# Copyright : Copyright (c) 2026 AppDevForAll
#
# build-iiab-rootfs.sh sources this file and calls `smoke_rootfs <tarball>`. It reuses the
# builder's run_in_proot (the proot flags of PRootEngine.java) and its log helpers.
#
# Steps:
#   1. Extract the tarball into a throwaway folder at a different path than the build. This tests
#      what ships, including relocation (the device restores the image at another path).
#   2. Start the box as the app does: `pdsm start && tail -f /dev/null` in one proot.
#   3. Probe each service that pdsm lists as enabled. The list comes from the image itself
#      (usr/local/pdsm/services-enabled), so no tier table is kept here (lesson of K2GO-514).
#   4. Run `pdsm stop` in a second proot, as the app does, and check that no service survives.
#   5. Stop the proot and delete the folder. The published tarball is never changed, so the
#      secrets that the first start makes (K2GO-549) never ship.
#
# Network: the maps estimate probe reads a remote pmtiles header (pmtiles --dry-run).
# Returns 0 when every probe passed, else 1 (the log line gives the count).
# =============================================================================

SMOKE_WAIT_SECS="${SMOKE_WAIT_SECS:-180}"   # deadline for each service to answer after the start

smoke_rootfs() {
  local tarball="$1"
  local dir="${WORKDIR}/smoke-rootfs"
  local root="${dir}/installed-rootfs/iiab"
  # Not in OUTDIR: the bake uploads every file of OUTDIR to R2.
  local slog="${WORKDIR}/smoke-${TIER_NAME}-${ARCH}.log"
  local fails=0 t0 bgpid svc
  local body; body="$(mktemp)"

  s_ok()   { ok   "smoke OK   - $*"; }
  s_fail() { warn "smoke FAIL - $*"; fails=$((fails + 1)); }
  s_note() { log  "smoke      - $*"; }

  # HTTP code of a request; "000" when nothing answers. The body goes to $body.
  s_code() { curl -s -o "$body" -w '%{http_code}' --max-time 10 "$@" 2>/dev/null || true; }

  # Wait until URL answers with a code below 500, up to SMOKE_WAIT_SECS. Echo the last code.
  s_wait() {
    local url="$1" deadline=$((SECONDS + SMOKE_WAIT_SECS)) c="000"
    while (( SECONDS < deadline )); do
      c="$(s_code "$url")"
      [[ "$c" =~ ^[234][0-9][0-9]$ ]] && break
      sleep 3
    done
    echo "$c"
  }

  # The seeded first admin account exists and still takes the factory password. The
  # status comes from dash-node (K2GO-552), the one place that knows the accounts.
  s_cred() {
    local name="$1" c
    c="$(s_code "http://127.0.0.1:4000/api/credentials/${name}/status")"
    if [[ "$c" == 200 ]] && grep -q '"state":"ok"' "$body" && grep -q '"factoryDefault":true' "$body"; then
      s_ok "${name}: seeded admin account signs in"
    else
      s_fail "${name}: seeded admin account (HTTP ${c}: $(head -c 200 "$body"))"
    fi
  }

  # K2GO-626: the access log keeps no client ID (K2GO-559). One request with a marker path, a
  # marker User-Agent and a marker X-Forwarded-For; its log line must start with "- -" (no client
  # address) and hold neither 127.0.0.1 nor a marker. The path is the one dash-node purges
  # (static/dashboard/sockets/log-less.ts).
  s_access_log() {
    local log="$root/var/log/nginx/access.log" id="k2go-smoke-$$-$RANDOM" line="" i
    local ua="k2go-smoke-agent-$RANDOM" xff="203.0.113.$((RANDOM % 254 + 1))"
    s_code -A "$ua" -H "X-Forwarded-For: $xff" "http://127.0.0.1:8085/$id" >/dev/null
    for i in 1 2 3 4 5; do
      line="$(grep -F "/$id " "$log" 2>/dev/null | tail -n 1)"
      [[ -n "$line" ]] && break
      sleep 1
    done
    if [[ -z "$line" ]]; then
      s_fail "nginx: no access.log line for the marker request (${log#"$root"})"
    elif [[ "$line" != "- - "* ]] || [[ "$line" == *127.0.0.1* || "$line" == *"$ua"* || "$line" == *"$xff"* ]]; then
      s_fail "nginx: the access log can identify a user: $line"
    else
      s_ok "nginx: the access log keeps no client address, User-Agent or X-Forwarded-For"
    fi
  }

  log "[smoke] K2GO-542: smoke test of ${tarball##*/}"
  t0=$SECONDS
  rm -rf "$dir"; mkdir -p "$dir"
  tar -xzf "$tarball" -C "$dir" || { warn "smoke FAIL - cannot extract ${tarball##*/}"; rm -f "$body"; return 1; }
  [[ -x "$root/usr/local/bin/pdsm" ]] || { warn "smoke FAIL - no pdsm in the extracted image"; rm -f "$body"; return 1; }
  # The app writes resolv.conf at run time (the builder removes it before packaging).
  printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > "$root/etc/resolv.conf"
  mkdir -p "$PROOT_TMP"; chmod 1777 "$PROOT_TMP"
  s_note "extract: $((SECONDS - t0)) s"

  # Static: the programs in the tree match the arch in the identity file (K2GO-571 class).
  local want elf
  want="$(grep -oE '"arch":"[^"]+"' "$root/.k2go-rootfs.json" | cut -d'"' -f4)"
  elf="$(od -An -tu1 -j4 -N1 "$root/usr/bin/env" | tr -d ' ')"
  case "${want}:${elf}" in
    arm64-v8a:2|armeabi-v7a:1) s_ok "ELF class of usr/bin/env matches the identity arch ${want}" ;;
    *) s_fail "ELF class ${elf} of usr/bin/env does not match the identity arch ${want}" ;;
  esac

  # 2) Start the box. The background job is a subshell; proot is its child.
  t0=$SECONDS
  ROOTFS="$root" run_in_proot "/usr/local/bin/pdsm start && tail -f /dev/null" >"$slog" 2>&1 &
  bgpid=$!

  # 3) Probe each enabled service.
  local enabled; enabled="$(ls "$root/usr/local/pdsm/services-enabled" 2>/dev/null | sort)"
  s_note "services enabled: $(echo $enabled)"
  local c
  for svc in $enabled; do
    case "$svc" in
      00-k2go-box-identity)
        # A one-shot step: it ran when the per-box machine-id exists after the start.
        local deadline=$((SECONDS + SMOKE_WAIT_SECS))
        until [[ -s "$root/etc/machine-id" ]] || (( SECONDS >= deadline )); do sleep 2; done
        if [[ -s "$root/etc/machine-id" ]]; then s_ok "$svc: first-start identity step ran"
        else s_fail "$svc: no machine-id after the first start"; fi ;;
      nginx)
        c="$(s_wait "http://127.0.0.1:8085/")"
        if [[ "$c" =~ ^[234] ]]; then s_ok "nginx: front page answers ($c)"; s_access_log
        else s_fail "nginx: front page (HTTP $c)"; fi ;;
      dash-node)
        c="$(s_wait "http://127.0.0.1:4000/api/system/version")"
        local pkg; pkg="$(grep -oE '"version"[^,}]*' "$root/library/dashboard/package.json" | head -1 | cut -d'"' -f4)"
        if [[ "$c" == 200 ]] && grep -q "\"version\":\"${pkg}\"" "$body"; then s_ok "dash-node: /system/version is ${pkg}"
        else s_fail "dash-node: /system/version (HTTP $c, want ${pkg}: $(head -c 120 "$body"))"; fi
        if sh "$root/opt/iiab-android/tools/dashboard-smoketest.sh" "http://127.0.0.1:4000/api" >>"$slog" 2>&1; then
          s_ok "dash-node: dashboard-smoketest.sh"
        else s_fail "dash-node: dashboard-smoketest.sh (see ${slog##*/})"; fi ;;
      conex-core)
        c="$(s_wait "http://127.0.0.1:9500/v1/version")"
        local cv; cv="$(grep -oE '^VERSION *= *"[^"]+"' "$root/opt/conex-core/conex_core/__init__.py" | cut -d'"' -f2)"
        if [[ -n "$cv" && "$c" == 200 ]] && grep -q "\"version\": *\"${cv}\"" "$body"; then s_ok "conex-core: /v1/version is ${cv}"
        else s_fail "conex-core: /v1/version (HTTP $c, want ${cv}: $(head -c 120 "$body"))"; fi ;;
      kolibri)
        c="$(s_wait "http://127.0.0.1:8009/api/public/info/")"
        [[ "$c" == 200 ]] && s_ok "kolibri: public info answers" || s_fail "kolibri: /api/public/info/ (HTTP $c)" ;;
      calibre-web)
        c="$(s_wait "http://127.0.0.1:8083/login")"
        [[ "$c" == 200 ]] && s_ok "calibre-web: login page answers" || s_fail "calibre-web: /login (HTTP $c)" ;;
      forgejo)
        c="$(s_wait "http://127.0.0.1:3300/api/healthz")"
        [[ "$c" == 200 ]] && s_ok "forgejo: /api/healthz passes" || s_fail "forgejo: /api/healthz (HTTP $c)"
        c="$(s_code "http://127.0.0.1:3300/api/v1/repos/search?limit=50")"
        s_note "forgejo: public repos visible: $(grep -o '"full_name"' "$body" | wc -l) (HTTP $c)" ;;
      kiwix)
        c="$(s_wait "http://127.0.0.1:8085/kiwix/")"
        [[ "$c" =~ ^[234] ]] && s_ok "kiwix: /kiwix/ answers ($c)" || s_fail "kiwix: /kiwix/ (HTTP $c)"
        # K2GO-685: with a library that it cannot read, kiwix-serve can answer with no books.
        c="$(s_code "http://127.0.0.1:8085/kiwix/catalog/v2/entries?count=1")"
        [[ "$c" == 200 ]] && grep -q '<entry>' "$body" && s_ok "kiwix: the library has a book" \
          || s_fail "kiwix: no book in the library (HTTP $c)"
        # K2GO-659: confirms on the image what tests/kiwix/old-engine checks before the bake.
        local eng; eng="$(python3 "$(dirname "${BASH_SOURCE[0]}")/kiwix_old_engine_check.py" --base http://127.0.0.1:8085 2>&1)" \
          && s_ok "kiwix: ${eng#OK }" || s_fail "kiwix: ${eng#FAIL }" ;;
      *)
        # A service with no probe gives a warning only, not a failure: add a probe when the
        # warning shows.
        warn "smoke WARN - $svc: no probe yet" ;;
    esac
  done

  # Probes through dash-node that need the other services up, so they run after the loop.
  if [[ -x "$root/usr/local/pdsm/services-enabled/dash-node" ]]; then
    local cred
    for cred in kolibri calibre forgejo; do
      [[ -x "$root/usr/local/pdsm/services-enabled/${cred/calibre/calibre-web}" ]] && s_cred "$cred"
    done
    if [[ -f "$root/opt/iiab/maps/tile-extract/tile-extract.py" ]]; then
      # A box of about 1 km: the estimate must parse (K2GO-540). Network: pmtiles --dry-run.
      c="$(curl -s -o "$body" -w '%{http_code}' --max-time 90 -H 'Content-Type: application/json' \
            -d '{"box":"-0.13,51.50,-0.12,51.51"}' "http://127.0.0.1:4000/api/maps/estimate" 2>/dev/null || true)"
      if [[ "$c" == 200 ]] && grep -q '"ok":true' "$body"; then s_ok "dash-node: POST /maps/estimate ($(head -c 120 "$body"))"
      else s_fail "dash-node: POST /maps/estimate (HTTP $c: $(head -c 200 "$body"))"; fi
    else
      s_note "maps: tile-extract.py not in this tier; no estimate probe"
    fi
  fi

  # K2GO-657: the developer kit (Code on the Go, add-ons, build assets, phyphox) serves its content. Each
  # tier promises these parts (iiab-android enables them); a part that the image has on top is checked
  # too. The check prints one OK or FAIL line for each part.
  local kit line; local -a parts=()
  case "$TIER_NAME" in
    basic)    parts=(code phyphox) ;;
    standard) parts=(code code_addons phyphox) ;;
    full)     parts=(code code_addons code_assets phyphox) ;;
    matomo)   ;;
    *)        s_fail "kit: no list of parts for the tier ${TIER_NAME}" ;;
  esac
  kit="$(python3 "$(dirname "${BASH_SOURCE[0]}")/kit_content_check.py" --root "$root" --expect "${parts[@]}" 2>&1)" || true
  while IFS= read -r line; do
    case "$line" in
      "OK "*) s_ok "kit: ${line#OK }" ;;
      *)      s_fail "kit: ${line#FAIL }" ;;
    esac
  done <<<"$kit"

  # pdsm start failed when its proot is gone: proot then ends every service with it.
  if kill -0 "$bgpid" 2>/dev/null; then s_ok "pdsm start: the box proot is still up"
  else s_fail "pdsm start: the box proot exited (see ${slog##*/})"; fi
  s_note "start + probes: $((SECONDS - t0)) s"

  # 4) Stop as the app does, in a second proot, then look for survivors (K2GO-544 class).
  t0=$SECONDS
  local stop_out; stop_out="$(ROOTFS="$root" run_in_proot "/usr/local/bin/pdsm stop" 2>&1)"
  printf '%s\n' "$stop_out" >>"$slog"
  if printf '%s' "$stop_out" | grep -qi 'forcefully'; then
    s_fail "pdsm stop: a service was forcefully stopped ($(printf '%s' "$stop_out" | grep -i forcefully | head -3 | tr '\n' ' '))"
  else
    s_ok "pdsm stop: every service stopped"
  fi
  # PHP is not tested: no K2Go service uses it, and it must stay disabled (tests/README.md).
  local pat='nginx|kolibri|kiwix-serve|calibre|forgejo|conex_core|dist/server.js'
  local left; left="$(pgrep -f "$pat" | xargs -r ps -o pid=,ppid=,lstart=,args= -p 2>/dev/null | grep -v -e pgrep -e smoke-rootfs -e build-iiab-rootfs || true)"
  if [[ -n "$left" ]]; then s_fail "processes left after pdsm stop (pid ppid start args): $(echo "$left" | head -5 | tr '\n' ';')"
  else s_ok "no service process left after pdsm stop"; fi
  s_note "stop: $((SECONDS - t0)) s"

  # 5) End the proot that holds `tail -f`. $bgpid can be proot itself (bash runs the last
  #    command of a background job without a fork), so signal it and its children. proot ends
  #    its tracees when it exits (--kill-on-exit). A process left alive keeps proot up, so the
  #    wait has a deadline, then SIGKILL.
  kill -TERM "$bgpid" 2>/dev/null || true
  pkill -TERM -P "$bgpid" 2>/dev/null || true
  local i
  for i in $(seq 1 15); do kill -0 "$bgpid" 2>/dev/null || break; sleep 1; done
  if kill -0 "$bgpid" 2>/dev/null; then
    warn "smoke: the box proot did not end after SIGTERM; sending SIGKILL"
    pkill -KILL -P "$bgpid" 2>/dev/null || true
    kill -KILL "$bgpid" 2>/dev/null || true
  fi
  wait "$bgpid" 2>/dev/null || true
  [[ "$KEEP_ROOTFS" -eq 1 ]] || rm -rf "$dir"
  rm -f "$body"
  # A test bake keeps no files, so show the end of the box log in the job output.
  if (( fails > 0 )); then
    warn "smoke: last lines of ${slog##*/}:"
    tail -n 60 "$slog" >&2 || true
  fi
  log "[smoke] ${fails} failed probe(s). Log: ${slog}"
  (( fails == 0 ))
}
