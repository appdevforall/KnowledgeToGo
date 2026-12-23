# Local rootfs mirror (expert tool)

A phone can download the rootfs (the offline library system, 1.5 to 4 GB) from a computer on
the same network, not from the internet. Use it when you install many phones in one place, for
example in a school: the computer downloads each file one time, and each phone gets it at LAN
speed.

This is an expert tool, like the terminal. No screen in the app turns it on. You need a computer
with about 16 GB of free disk, a shell, and the app terminal on each phone.

## What it changes, and what it does not change

- It changes only the source of the rootfs download (Step 1, System) for the 3 editions (Basic,
  Standard, Full) and the 2 ABIs (arm64-v8a, armeabi-v7a).
- It does not change the download of modules, ZIM files, maps or Kolibri content. These still
  come from the internet or from the box.
- It does not change the system reset: the Debian base still comes from the internet.

## Security

The mirror uses plain HTTP. The trust does not come from the network: it comes from our
signature. Before the phone downloads a byte of the rootfs, it gets the signature file
(`.minisig`) from the mirror and checks it with the public key in the app. The signed text names
the SHA-256 of the pointer file (`.meta4`), and the file name, size and SHA-256 of the rootfs for
the edition and ABI that you selected. If one value does not agree, the download does not start.
A reinstall runs this check, and asks for the rootfs file and its size, before it erases the system.
After the download, the normal SHA-256 and signature checks run as for a download from the
internet.

Thus a mirror cannot give a phone a rootfs that we did not build and sign.

A mirror CAN give a phone an OLDER rootfs that we signed. The phone accepts any build that we
signed. Use a mirror that you control, on a network that you trust, and refresh it when a new
build is published.

## 1. Fill the mirror

On a Linux computer (or WSL) with `bash`, `curl` and `sha256sum`:

```bash
DRY_RUN=1 bash tools/rootfs-mirror/sync-rootfs-mirror.sh ~/k2go-mirror   # show the plan and the size
bash tools/rootfs-mirror/sync-rootfs-mirror.sh ~/k2go-mirror             # download and check
```

The script copies the current files from the rootfs store into `~/k2go-mirror/rootfs/`. It
checks the size and SHA-256 of each rootfs, and checks that its signature names the same values.
It moves the pointer files in last, so the mirror never points to a missing file. All 6 files
are about 15.6 GB. It downloads up to 6 files at the same time; for a slow or shared connection,
set for example `PARALLEL=2`. If a download stops, run the script again: it continues.

To copy less, set `TIERS` or `ABIS`, for example `TIERS=basic ABIS=armeabi-v7a`. To refresh, run
the script again. Add `--prune` to remove the old builds. Add `--verify` to check also the SHA-256
of the files that are already there, for example after you moved the folder to another disk: the
script gets a damaged file again. It needs the internet.

## 2. Serve the mirror

Use a server that sends byte ranges, so that a download can resume:

```bash
sudo apt install rclone                                   # one time
cd ~/k2go-mirror && rclone serve http . --addr :8000 --dir-cache-time 0s
```

Ctrl+C stops it. Keep `--dir-cache-time 0s`: with the default value, rclone can send a changed
pointer file with the old size, and the phone refuses it.

Other servers:

- `busybox httpd -p 8000 -h ~/k2go-mirror` (stop: `pkill -f "busybox httpd -p 8000"`).
- `python3 -m http.server 8000` works, but it sends no byte ranges. The phone then uses one
  connection, and a paused download starts again from zero.

## 3. Point the phone at the mirror

1. Open the Settings tab of the app.
   - The phone has a system: tap Settings.
   - A new phone, or a phone whose install failed: in "Set up your library", tap "Copy from a
     phone". You do not copy anything: this choice opens the app without a system. Then tap
     Settings. (After a failed install, "Set up your library" is behind Recover > Reinstall the
     system > Erase and reinstall.)
2. Tap Advanced > Terminal (Debian).
3. Do NOT type `iiab -l`. The first shell is the right place: there `~` is the app folder.
   (In Debian, `~` is `/root`, and the app does not read it there.)
4. Type, with the address of your computer:

   ```
   echo http://192.168.1.100:8000/rootfs > ~/enable-local-rootfs
   cat ~/enable-local-rootfs
   ```

5. Hide the terminal: touch and hold the handle at its top until "Terminal unlocked" shows, then
   swipe down from the handle.
6. Tap Settings > Backups & recovery > Reinstall the system > Erase and reinstall > Internet
   download. This is the same path for a new phone. In Step 1, only the editions that the mirror
   has can be selected.

A reinstall erases the system and its content. The app checks the mirror first (see Security). If
the mirror does not answer or its files are not correct, it stops and erases nothing.

On a debug build with adb, this also works:
`adb shell run-as org.appdevforall.k2go sh -c 'echo http://192.168.1.100:8000/rootfs > files/enable-local-rootfs'`

The file stays on that phone only. Android backup, device transfer and Clone do not copy it.

## 4. Turn it off

In the same terminal shell: `rm ~/enable-local-rootfs`. The phone then downloads from the
internet again. Remove the file before you give the phone to a user: with the file, the phone
never uses the internet for the rootfs, also when the mirror is gone.

## What you see when something is wrong

| What you see | Cause | What to do |
|---|---|---|
| In Step 1, all editions are gray | The phone cannot reach the mirror, or the address in the file is wrong | Check the server, the address and the Wi-Fi. Or remove the file |
| One edition is gray | The mirror does not have it for the ABI of this phone | Copy it (`TIERS`, `ABIS`) and refresh |
| "The library was not installed", and nothing was deleted | The mirror does not answer, its signature check failed (old or changed files), or a rootfs file is missing or cut | Check the server, run the sync script again, and repeat |
| "Installation interrupted" | The mirror stopped during the download, or a rootfs file has damaged bytes. The system is already erased | Repair the mirror, then Recover > Reinstall the system. To change the address, see section 3, step 1 |

The app shows no special text for the mirror. With adb, the cause is in the log:
`adb logcat -s IIAB-Aria2-Native LocalRootfsMirror MirrorEditions`. Look for `Local mirror gate`.

## Known limits

- The check before the erase does not read the full rootfs file. Damaged bytes inside a file of
  the right size show only in the download, and then the old system is already erased. If you
  have a doubt about the disk, run the sync script with `--verify` first.
- On a Wi-Fi network without internet, some phones send traffic over mobile data, and then they
  cannot reach the mirror. Turn off mobile data during the install (K2GO-661).
- The reset of the system still downloads the Debian base (about 35 MB) from the internet.
- The phone accepts an older signed build (see Security).
