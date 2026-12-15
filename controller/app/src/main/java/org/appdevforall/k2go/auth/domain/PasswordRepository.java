/*
 * ============================================================================
 * Name        : PasswordRepository.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-552. Port to the box admin passwords (Kolibri, Calibre-Web, Forgejo). The box
 *               changes the password inside the service and keeps its stored copy in step.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.domain;

public interface PasswordRepository {

    /** Why a request failed, as the box reports it. NOT_GENERATED: a reveal was asked for a password
     *  the app did not generate (K2GO-649), so it is never shown. */
    enum Failure { WEAK_PASSWORD, MISMATCH, BUSY, UNREACHABLE, REJECTED, NOT_GENERATED, FAILED }

    interface Callback<T> {
        void onResult(T value);
        void onFailure(Failure failure);
    }

    /** The outcome of a randomize (K2GO-649). {@code password} is non-null only when {@code verified}
     *  is true: the box returns the new value only when the stored copy already signs in (in sync). */
    final class RandomizeResult {
        public final boolean verified;
        public final String password;

        public RandomizeResult(boolean verified, String password) {
            this.verified = verified;
            this.password = password;
        }
    }

    void status(String service, Callback<PasswordState> cb);

    /** Sets a strong random password and marks it app-generated. Resolves with the new value only
     *  when it verified in sync (K2GO-649). */
    void randomize(String service, Callback<RandomizeResult> cb);

    /** The stored password, returned only when the app generated it and the stored copy signs in now
     *  (K2GO-649). Fails NOT_GENERATED / MISMATCH / UNREACHABLE otherwise; never leaks a value. */
    void reveal(String service, Callback<String> cb);

    /** Sets a new password. The result is TRUE when the service confirmed the new sign-in. */
    void change(String service, String newPassword, Callback<Boolean> cb);

    /** Puts the factory password back. The result is TRUE when the service confirmed it. */
    void reset(String service, Callback<Boolean> cb);

    /** Stores the password the service uses now (changed outside the app). The box checks it first. */
    void repair(String service, String username, String password, Callback<Boolean> cb);
}
