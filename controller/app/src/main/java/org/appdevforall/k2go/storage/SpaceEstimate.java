/*
 * ============================================================================
 * Name        : SpaceEstimate.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-5105. Estimate the extracted (uncompressed) footprint of a
 *               compressed archive when no measured value exists. The rootfs now
 *               carries a measured size (ADFA-5110), so this only backs RESTORE:
 *               user backups are created on-device and don't record their
 *               original size, so all we have is the archive's compressed size
 *               (File.length() when the file is picked) times a factor. 2.2x sits
 *               above the ~1.63–1.80x a rootfs-shaped archive expands (the max
 *               measured across tiers), so the guard errs toward refusing; the
 *               StorageGuard margin adds more slack on top. A heuristic: when the
 *               backup's companion gives its real tar size (K2GO-569/570), that
 *               size wins (K2GO-603). Pure JVM, unit-testable, overflow-safe.
 * ============================================================================
 */
package org.appdevforall.k2go.storage;

public final class SpaceEstimate {

    private SpaceEstimate() {}

    // 2.2x. Kept as a fraction (not a double) so the math is exact and overflow-safe.
    public static final int UNCOMPRESSED_NUMERATOR = 22;
    public static final int UNCOMPRESSED_DENOMINATOR = 10;

    /**
     * K2GO-372: what a restore needs free <em>at once</em>, in bytes — the staged copy of the picked
     * archive plus the tree it expands into, because both are on disk together: the copy is not deleted
     * until the extraction has finished.
     *
     * <p>The guard used to be asked only about the expansion, and only once the copy was already
     * written, so the copy itself was never covered: a device with room for neither filled up mid-copy
     * and reported it as an unreadable file. Ask this before copying; the post-copy check still asks
     * {@link #expandedSize} on the real staged file, where the copy is already spent.
     *
     * @param knownTarBytes the measured tar size from the backup's companion, or 0 when unknown.
     */
    public static long peakForRestore(long compressedBytes, long knownTarBytes) {
        long c = Math.max(0L, compressedBytes);
        long expanded = expandedSize(c, knownTarBytes);
        long peak = c + expanded;
        return peak < expanded ? Long.MAX_VALUE : peak;   // saturate on overflow
    }

    /**
     * K2GO-603: the tree a restore writes, in bytes: the measured tar size when the companion gives
     * one, else the estimate. The 2.2x guess refused backups that fit (a 3.76 GiB archive of a
     * 6.13 GiB tar was taken as 8.27 GiB).
     */
    public static long expandedSize(long compressedBytes, long knownTarBytes) {
        return knownTarBytes > 0L ? knownTarBytes : fromCompressed(compressedBytes);
    }

    /** Conservative uncompressed-size estimate from a compressed size, in bytes. */
    public static long fromCompressed(long compressedBytes) {
        long c = Math.max(0L, compressedBytes);
        long est = (c / UNCOMPRESSED_DENOMINATOR) * UNCOMPRESSED_NUMERATOR
                 + ((c % UNCOMPRESSED_DENOMINATOR) * UNCOMPRESSED_NUMERATOR) / UNCOMPRESSED_DENOMINATOR;
        return est < c ? Long.MAX_VALUE : est;   // saturate on overflow (factor >= 1, so est >= c)
    }
}
