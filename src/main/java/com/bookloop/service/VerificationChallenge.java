package com.bookloop.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;

import org.mindrot.jbcrypt.BCrypt;

record VerificationChallenge(String hash, int failedAttempts) {
    static final Duration LIFETIME = Duration.ofMinutes(10);
    static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);
    static final int MAX_FAILED_ATTEMPTS = 5;

    static String newCode(SecureRandom random, VerificationChallenge previous) {
        String code;
        do {
            code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        } while (previous != null && previous.matches(code));
        return code;
    }

    static VerificationChallenge hashCode(String code) {
        return new VerificationChallenge(BCrypt.hashpw(code, BCrypt.gensalt()), 0);
    }

    static VerificationChallenge read(String stored) {
        if (stored == null) {
            return null;
        }
        int separator = stored.indexOf(':');
        if (separator < 0) {
            return new VerificationChallenge(stored, 0);
        }
        return new VerificationChallenge(stored.substring(0, separator),
                Integer.parseInt(stored.substring(separator + 1)));
    }

    String storedValue() {
        return hash + ":" + failedAttempts;
    }

    boolean matches(String code) {
        return BCrypt.checkpw(code, hash);
    }

    boolean locked() {
        return failedAttempts >= MAX_FAILED_ATTEMPTS;
    }

    VerificationChallenge afterFailure() {
        return new VerificationChallenge(hash, failedAttempts + 1);
    }
}
