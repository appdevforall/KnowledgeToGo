# ADR-K2GO-576 : Clone adds a USB cable path (Android Open Accessory)

- Status: Accepted
- Date: 2026-11-16
- Ticket: K2GO-576
- Author: AppDevForAll
- Evidence: [Phone to phone transfer speed: test results](https://appdevforall.atlassian.net/wiki/spaces/KTGPD/pages/1120501761)
  (measurements with the `tools/xfer-bench` test APK)

## Decision in one line

Clone keeps rsync as its only transfer engine. A USB-C cable between the two phones carries a
second rsync session over an Android Open Accessory (AOA) byte stream, in parallel with the
existing Wi-Fi session, and the library is split between the two.

## Context (facts)

- Clone today: the sender starts a read-only rsync daemon (`RsyncManager.startServer`), the
  receiver pulls with `rsync://user@host:port/module` (`RsyncConfig.clientArgs`: `-a --delete
  --partial`). The link is the same Wi-Fi router, or a hotspot that the app starts by itself
  (`LocalHotspotManager`: a Wi-Fi Direct group, fallback LocalOnlyHotspot). The hotspot band
  default is Automatic (`HotspotBand.DEFAULT`, K2GO-561). The transport port is
  `sync/transport/TransportEngine`.
- Measured on a OnePlus 7T, a Samsung A16 and an OPPO CPH2557 (no root):
  - The bottleneck is the radio of the slower phone. Low-end phones have Wi-Fi 5 with one
    stream (433 Mbps): about 42 MB/s on a 5 GHz phone hotspot, 33-40 MB/s through a router,
    8-9 MB/s on 2.4 GHz.
  - AOA between two phones works without root on all three phones. On USB 2.0 it carries
    19-25 MB/s. The cable type made no difference (four cables, up to 2 m).
  - **A 5 GHz hotspot plus AOA at the same time gave 61-66 MB/s, about +50% over the hotspot
    alone**, on two pairs: 7T to A16, and A16 to OPPO (two low-end MediaTek phones). The two
    paths add up (about 95% of the sum): the hotspot speed did not change with AOA running.
  - The USB host role is decided at plug-in and the app cannot change it. A MediaTek phone as
    USB host accepts only 16 KB bulk transfers and receives at about 7 MB/s; as accessory it
    receives at about 20 MB/s. The 7T as host accepted 128 KB transfers.
  - USB tethering (an IP link over the cable) does not work without root on these phones.
    A USB Ethernet adapter is slower than the phone's own Wi-Fi.
  - rsync reaches about 77% of a fast link on the real library (64,625 files); the loss is the
    cost per file.
- AOA is a public Android API (`android.hardware.usb`, since Android 3.1). It needs no
  permission in the manifest, only the optional features `usb.host` and `usb.accessory`, and a
  one-time user dialog on each phone.

## Decision

1. **rsync stays the engine on both paths.** The cable path does not get its own file
   protocol. Integrity, `--partial` resume, the exclude list, auth and progress stay as they are.
2. **A local TCP relay carries rsync over AOA.** On the receiver, the app listens on
   `127.0.0.1:<port>` and forwards the bytes into the AOA stream. On the sender, the app reads
   the AOA stream and connects to its own rsync daemon on `127.0.0.1`. The rsync client uses
   `rsync://user@127.0.0.1:<port>/module`. No change to `rsyncd.conf` or to the rsync argv.
3. **A small framed protocol on the AOA stream.** Frames carry a type (reset, hello, open,
   data, close), a channel id and a length, so that the dry-run and the transfer can use the
   cable one after the other, and so that a new session can discard old bytes (the test APK
   showed that bytes from a failed run stay in the link). The hello frame carries the same
   pairing data as the QR code (address, port, user, password, sizes), so the cable can replace
   the scan. Later frames (bye, wifi, done) carry the sender's stop, the receiver's Wi-Fi
   verdict, and the end of the copy (K2GO-584). An older peer reads an unknown frame type as a
   bad frame and closes the link.
4. **The library is split between the two paths by a shared work queue.** The dry-run gives the
   file list. It is cut into chunks of similar size. The Wi-Fi rsync and the cable rsync each
   take the next chunk (`--files-from`) until the queue is empty. A faster path takes more
   chunks; a path that fails puts its chunk back in the queue, and the other path finishes it
   (`--partial` keeps what arrived). A cable plugged in during the transfer takes the next
   free chunk. After the queue is empty, one last whole-tree run with `--delete` removes
   extra files and confirms that nothing is missing.
5. **The USB roles are detected, not chosen.** The phone that is the USB host runs the AOA host
   side. The sender should be the host: when the receiver is the host, the cable still works
   but carries less (about 7 MB/s on MediaTek). The host starts with 128 KB transfers and drops
   to 16 KB on the first bulk error.
6. **Without Wi-Fi, the hotspot asks for 5 GHz.** Automatic stays the default when the phone is
   on a Wi-Fi network (K2GO-561). When the phone has no Wi-Fi network, Clone asks for 5 GHz and
   falls back to 2.4 GHz only when 5 GHz fails.
7. **The cable path is optional, and it acts only inside Clone with the roles set.** One
   phone is on Send and the other on Receive; the cable never starts anything outside that
   screen, and the app does not guess the roles. With no cable, Clone works as today. With a
   cable and no Wi-Fi, the cable carries the whole library. With the sender's hotspot verified
   and a cable, the cable replaces the QR scan and both paths run at once.
8. **Both sides know the state, with rsync's own daemon hooks (no wrapper around the binary).**
   Today only the receiver knows the result (it reads the rsync output and exit code); the
   sender's daemon logs to `/dev/null`. The sender's `rsyncd.conf` adds:
   - `post-xfer exec`: the daemon runs a command after each transfer with `RSYNC_EXIT_STATUS`,
     `RSYNC_PID`, `RSYNC_HOST_ADDR` and `RSYNC_USER_NAME` in its environment. The command appends
     one line to a status file in the app cache.
   - `transfer logging = yes` with a `log format` of file name and bytes: one line per file sent,
     to a log file in the app cache. This gives the sender its own progress.
   The app watches both files with a `FileObserver` (no polling). On the cable path the relay
   also counts the bytes it forwards.
   (Changed by Amendment 1: the daemon log and a status pushed by the receiver, no
   `post-xfer exec`.)

## User interface

The Clone screen shows two status rows: Wi-Fi and USB cable. One rule (`LinkRule`, pure JVM)
picks the colour and the text for both rows on both phones (K2GO-584):

- **Green:** the path is verified, or it carries data.
- **Grey:** waiting (for the code or for the other phone), not used, optional, or done.
- **Amber:** the user must do something, and no other path can carry the copy (the USB
  dialog; after pairing, no Wi-Fi path and no cable; Wi-Fi off and no cable).
- No red in these rows: a failed copy goes to the "Copy stopped" dialog.

- **Wi-Fi, receiver:** it asks the sender's rsync port: the hotspot gateway before pairing, the
  paired address after (no network scan, no location permission). Before pairing a silent
  gateway means "not known yet" (the phone may be on a router), so the row is grey and says the
  other phone is checked after the code. The band is shown; 2.4 GHz is slower, not a warning.
  The network name is not shown: it needs the location permission.
- **Wi-Fi, sender:** its hotspot (starting, waiting, phones joined) or its Wi-Fi network. It turns
  green when a phone joins the hotspot or when the receiver's verdict "reaches" arrives over the
  cable.
- **USB cable:** grey with no cable, amber while it waits for the USB dialog, green when
  linked, with the speed while it carries data. After a copy over the cable both phones say
  that the cable can be removed: the receiver sends a done frame before it closes the link, and
  the sender also shows it in the Clone notification.
- One progress bar: the sum of both paths.

## Lifecycle (who starts, who stops, what if the process dies)

- The AOA session belongs to the Clone foreground service on each side (sender:
  `CloneShareService`; receiver: the service that runs the pull). It starts on the
  `USB_ACCESSORY_ATTACHED` intent or when the host finds the accessory, and stops on detach,
  on "Stop sharing", or when the transfer ends.
- The relay and its rsync child stop with the session. A chunk in progress is put back in the
  queue; rsync `--partial` keeps the partial file for the next attempt.
- The status file and the transfer log belong to the sender's Clone service: it creates them
  when the daemon starts and deletes them when the daemon stops. A stale file from a dead
  process is deleted at the next daemon start.
- If the app process dies, both sides lose the session. The cable then shows no app on the
  accessory side and the host write fails; the next Clone start sends a reset frame first. No
  state is persisted for the cable path.

## Alternatives considered

- **USB tethering:** no root path on the tested phones (vendor gadget type, host drivers and the
  Ethernet name filter differ). Rejected.
- **MTP through the system file picker:** works, but about 10 MB/s and needs the user to pick
  files. Rejected.
- **A cable-only protocol without rsync:** more code to own for integrity and resume, against
  the rule to prefer proven tools. Rejected.
- **Wi-Fi on 2.4 GHz and 5 GHz at the same time ("software MLO"):** needs dual station
  concurrency, which most low-end phones do not have, and 2.4 GHz adds only 8-9 MB/s. One radio
  that splits time between two channels was slower in K2GO-561. Not now.
- **A tar or ZIP archive mounted as a file system on the receiver:** the library is a live Linux
  tree (databases, services) in app-private storage; mounting an archive needs FUSE (root).
  Not applicable.
- **USB Ethernet adapter, Wi-Fi plus Ethernet:** slower than the phone's own Wi-Fi; about +10%
  together on the 7T. Rejected.

## Consequences

- New code: the AOA session (host and accessory), the relay, the frame protocol, the chunk queue
  and a second rsync client. They live in a feature package under `sync/` with a domain part
  (frames, chunk planning) that is pure JVM and unit-tested.
- New manifest entries: the `USB_ACCESSORY_ATTACHED` intent filter with an accessory filter
  resource, and the optional `usb.host` / `usb.accessory` features. No new permission.
- Users see a one-time USB dialog on each phone.
- Risks to watch: the OPPO restarted once right after its hotspot was turned off at the end of a
  test; heat and battery with two paths at full speed; the accessory app must stay in the
  foreground or in a foreground service to read.

## Plan

1. Domain (pure JVM, tested): frames, the decoder, the chunk planner and queue, the dry-run
   file list.
2. Data: the AOA session (host and accessory), the relay, pairing over the cable, the chunked
   rsync runs on both paths at once.
3. Presentation: the two status rows, the hotspot check, the cable as a scan.
4. Measure with real files on two low-end phones (storage writes on the receiver), then tune the
   chunk size and the transfer size.

## Open questions

- AOA speed between two USB 3 phones (not measured; only one USB 3 phone was available).
- How much the receiver's storage writes reduce the total at 60+ MB/s.
- Whether the hotspot plus cable path should be the default when both phones support it, or an
  option.

## Amendment 1 (2026-12-04, K2GO-481): the daemon log and a receiver status replace post-xfer exec

Item 8 is changed. The facts and the reasons:

- The sender reads its own daemon log (`transfer logging = yes`, `log format = %o %b`): one
  `send <bytes>` line per file sent, with no file names and no addresses. The log also gives the
  start, the end and the exit of each session. `post-xfer exec` gives only the exit code that the
  log already gives, so it is not used.
- The log cannot tell "the copy is complete" from "the receiver stopped between two chunks": each
  chunk is a separate session that ends normally. So the receiver tells the sender. When its copy
  ends, the receiver pushes one line (`state=done|stopped id=<copy ID> pct=<n> exit=<code>`) to a
  second module of the sender's daemon, `k2go_status`. That module is write only, takes only the
  file `status`, has its own lock file, and uses the same user and secret as the share.
- The sender shows "complete" only from a `done` status with the copy ID of its share. A new
  session clears the status: it is a new copy or a retry.
- An older receiver does not push a status. Then the sender keeps the log rules as the fallback:
  5 s with no session after a copy on Wi-Fi is "done".
- On the cable, the DONE frame stays. It says that the cable can be removed. The receiver pushes
  its `done` status before it sends DONE and closes the link.
- The app reads the log and the status file with a 1 s poll, not with a `FileObserver`.
