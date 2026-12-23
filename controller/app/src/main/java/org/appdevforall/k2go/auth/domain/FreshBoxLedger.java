/*
 * ============================================================================
 * Name        : FreshBoxLedger.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-671. The state of the fresh-box password job: the services still due, and the
 *               result that waits for the screen. The install sets it, the job changes it, the screen
 *               clears the result when it shows it. It is stored, so it survives a process death.
 *               Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class FreshBoxLedger {

    /** What the screen shows: the change result, and the services that reject the stored password
     *  (they have their own notice). */
    public static final class Outcome {
        public final SecureOutcome secure;
        public final List<String> mismatch;

        Outcome(SecureOutcome secure, List<String> mismatch) {
            this.secure = secure;
            this.mismatch = Collections.unmodifiableList(new ArrayList<>(mismatch));
        }
    }

    private final List<String> due;
    private final List<String> confirmed;
    private final List<String> failed;
    private final List<String> mismatch;
    private final Map<String, Integer> failedStarts;
    private boolean published;

    public FreshBoxLedger(List<String> due, List<String> confirmed, List<String> failed, List<String> mismatch,
                          Map<String, Integer> failedStarts, boolean published) {
        this.due = new ArrayList<>(due);
        this.confirmed = new ArrayList<>(confirmed);
        this.failed = new ArrayList<>(failed);
        this.mismatch = new ArrayList<>(mismatch);
        this.failedStarts = new LinkedHashMap<>(failedStarts);
        this.published = published;
    }

    /** A fresh install: every service is due, and an old result is dropped. */
    public static FreshBoxLedger armed(List<String> services) {
        List<String> none = Collections.emptyList();
        return new FreshBoxLedger(services, none, none, none, Collections.<String, Integer>emptyMap(), false);
    }

    public List<String> due() { return Collections.unmodifiableList(new ArrayList<>(due)); }
    public List<String> confirmed() { return Collections.unmodifiableList(new ArrayList<>(confirmed)); }
    public List<String> failed() { return Collections.unmodifiableList(new ArrayList<>(failed)); }
    public List<String> mismatch() { return Collections.unmodifiableList(new ArrayList<>(mismatch)); }
    public Map<String, Integer> failedStarts() { return Collections.unmodifiableMap(new LinkedHashMap<>(failedStarts)); }
    public boolean published() { return published; }

    /** The service confirmed its new password. */
    public void confirm(String service) {
        forget(service);
        if (!confirmed.contains(service)) confirmed.add(service);
    }

    /** Not a case for the job: not installed, no admin account, or a password that the user set. */
    public void drop(String service) {
        forget(service);
    }

    /** The service rejects the stored password: its own notice speaks for it. */
    public void mismatch(String service) {
        forget(service);
        if (!mismatch.contains(service)) mismatch.add(service);
    }

    /** The change did not confirm in this box start. The service stays due for the next start, until
     *  {@link FreshBoxSecuring#MAX_FAILED_STARTS}; then it leaves the job and the reminder speaks for it. */
    public void fail(String service) {
        if (!failed.contains(service)) failed.add(service);
        final Integer before = failedStarts.get(service);
        final int n = (before == null ? 0 : before) + 1;
        if (n >= FreshBoxSecuring.MAX_FAILED_STARTS) {
            due.remove(service);
            failedStarts.remove(service);
        } else {
            failedStarts.put(service, n);
        }
    }

    /** The job has a result to show: something changed, failed or needs its own notice. */
    public boolean hasResult() {
        return !confirmed.isEmpty() || !failed.isEmpty() || !mismatch.isEmpty();
    }

    /** The job ended this box start with a result: the screen may show it. */
    public void publish() {
        published = hasResult();
    }

    /** The result for the screen, or null when nothing waits. */
    public Outcome outcome() {
        if (!published) return null;
        return new Outcome(new SecureOutcome(confirmed, failed), mismatch);
    }

    /** The screen showed the result. A service that is still due can give a new result later. */
    public void shown() {
        confirmed.clear();
        failed.clear();
        mismatch.clear();
        published = false;
    }

    private void forget(String service) {
        due.remove(service);
        failed.remove(service);
        failedStarts.remove(service);
    }
}
