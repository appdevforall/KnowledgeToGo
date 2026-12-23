/*
 * ============================================================================
 * Name        : ResetScript.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-670. The "iiab --reset" block of the host terminal script.
 * ============================================================================
 */
package org.appdevforall.k2go.proot.data;

/**
 * Builds the shell block that replaces the installed system with a clean Debian base.
 *
 * <p>Order matters: the base is downloaded and read in full before the wipe, so a failure there
 * erases nothing. SUCCESS shows only when the setup inside Debian ends with no error.
 *
 * <p>The block uses ROOTFS_DIR and PROOT_TMP_DIR, which the script sets before it. Pure, so it is
 * unit-tested on the JVM.
 */
public final class ResetScript {

    private ResetScript() {
    }

    /**
     * @param toolsDir     folder with the programs of the app (aria2c, tar, xz).
     * @param prootBin     path of the proot program.
     * @param baseUrl      folder URL of the Debian base files, with the last slash.
     * @param caCert       path of the CA file for the download.
     * @param dnsPrimary   first name server (an IP literal).
     * @param dnsSecondary second name server, or empty.
     */
    public static String build(String toolsDir, String prootBin, String baseUrl, String caCert,
                               String dnsPrimary, String dnsSecondary) {
        StringBuilder s = new StringBuilder();
        s.append("    echo -e '\\033[31m[WARNING] This will DESTROY the current Debian installation!\\033[0m'\n");
        s.append("    echo -n 'Are you sure you want to reset the system? [y/N]: '\n");
        s.append("    read ans\n");
        s.append("    if [ \"$ans\" != \"y\" ] && [ \"$ans\" != \"Y\" ]; then echo 'Aborted.'; exit 0; fi\n\n");
        // The system tar of Android 7 to 9 has no --strip-components: use the tools of the app first.
        s.append("    PATH=\"").append(toolsDir).append(":$PATH\"\n");
        s.append("    DL_DIR=\"/storage/emulated/0/Download\"\n");
        s.append("    ARCH=$(uname -m)\n");
        s.append("    if [ \"$ARCH\" = \"aarch64\" ]; then TERMUX_ARCH=\"aarch64\"; else TERMUX_ARCH=\"arm\"; fi\n");
        s.append("    TARBALL=\"debian-trixie-${TERMUX_ARCH}-pd-v4.29.0.tar.xz\"\n");
        s.append("    URL=\"").append(baseUrl).append("${TARBALL}\"\n");
        s.append("    CA_CERT=\"").append(caCert).append("\"\n\n");

        s.append("    echo -e '\\n\\033[36m[1/4] Downloading clean Debian base...\\033[0m'\n");
        // A .aria2 file next to the tarball means that the download did not finish: continue it.
        s.append("    if [ ! -f \"$DL_DIR/$TARBALL\" ] || [ -f \"$DL_DIR/$TARBALL.aria2\" ]; then\n");
        s.append("        aria2c --ca-certificate=\"$CA_CERT\" --dir=\"$DL_DIR\" --out=\"$TARBALL\" \"$URL\" || { echo -e '\\033[31mDownload failed! Nothing was deleted.\\033[0m'; exit 1; }\n");
        s.append("    else\n");
        s.append("        echo 'Base tarball found in Downloads. Skipping download.'\n");
        s.append("    fi\n");
        s.append("    xz -t \"$DL_DIR/$TARBALL\" || { echo -e '\\033[31mThe Debian base is damaged. Nothing was deleted.\\033[0m'; echo \"Delete $DL_DIR/$TARBALL and try again.\"; exit 1; }\n\n");

        s.append("    echo -e '\\033[36m[2/4] Wiping current environment...\\033[0m'\n");
        s.append("    rm -rf \"$ROOTFS_DIR\" 2>/dev/null || true\n");
        s.append("    mkdir -p \"$ROOTFS_DIR\"\n\n");

        s.append("    echo -e '\\033[36m[3/4] Extracting Debian (This may take a minute)...\\033[0m'\n");
        s.append("    tar --exclude='*/dev/*' --strip-components=1 -xJf \"$DL_DIR/$TARBALL\" -C \"$ROOTFS_DIR\" || true\n\n");

        s.append("    echo -e '\\033[36m[4/4] Bootstrapping environment via PRoot...\\033[0m'\n");
        s.append("    rm -f \"$ROOTFS_DIR/etc/resolv.conf\" 2>/dev/null || true\n");
        s.append("    echo 'nameserver ").append(dnsPrimary).append("' > \"$ROOTFS_DIR/etc/resolv.conf\"\n");
        if (!dnsSecondary.isEmpty()) {
            s.append("    echo 'nameserver ").append(dnsSecondary).append("' >> \"$ROOTFS_DIR/etc/resolv.conf\"\n");
        }
        s.append("    echo '127.0.0.1 localhost' > \"$ROOTFS_DIR/etc/hosts\"\n");
        s.append("    ").append(prootBin).append(" --sysvipc -0 --link2symlink -k 6.1.0 -r \"$ROOTFS_DIR\" \\\n");
        s.append("      -b /dev -b /proc -b /sys -b /storage/emulated/0:/sdcard \\\n");
        s.append("      -b \"$PROOT_TMP_DIR\":/tmp \\\n");
        s.append("      -b \"$PROOT_TMP_DIR\":/dev/shm \\\n");
        s.append("      -w /root /bin/bash -c '"
                + "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin && "
                + "export TMPDIR=" + ProotEnvironment.GUEST_TMPDIR + " && "
                + "export DEBIAN_FRONTEND=noninteractive && "
                + "apt-get update && apt-get install -y curl ca-certificates nano sudo && "
                + "curl -fsSL https://raw.githubusercontent.com/appdevforall/KnowledgeToGo/main/iiab-android -o /usr/local/sbin/iiab-android && "
                + "chmod +x /usr/local/sbin/iiab-android && "
                + "apt-get clean && apt-get autoremove -y && "
                // /tmp also holds the files of the running proot: keep those.
                + "find /tmp -mindepth 1 -maxdepth 1 ! -name \"proot-*\" -exec rm -rf {} + && "
                + "rm -rf /var/lib/apt/lists/* /root/.cache' || {\n");
        s.append("        echo -e '\\n\\033[31m[ERROR] The Debian setup did not finish. The old system is erased.\\033[0m'\n");
        s.append("        echo 'Check the internet connection and run iiab --reset again.'\n");
        s.append("        exit 1\n");
        s.append("    }\n\n");
        s.append("    echo -e '\\n\\033[32m[SUCCESS] System is clean and ready!\\033[0m'\n");
        return s.toString();
    }
}
