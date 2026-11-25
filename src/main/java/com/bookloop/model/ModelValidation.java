package com.bookloop.model;

import java.util.Locale;
import java.util.regex.Pattern;

final class ModelValidation {
    // jBCrypt emits a 60-character $2a$ hash including the salt and cost.
    private static final Pattern BCRYPT_HASH = Pattern.compile("\\$2a\\$\\d{2}\\$[./A-Za-z0-9]{53}");

    private ModelValidation() {
    }

    static <T> T required(T value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    static String text(String value, String field, int limit) {
        String trimmed = required(value, field).strip();
        if (trimmed.isEmpty() || trimmed.length() > limit) {
            throw new IllegalArgumentException(field + " must contain 1 to " + limit + " characters");
        }
        return trimmed;
    }

    static String optionalText(String value, String field, int limit) {
        return value == null || value.isBlank() ? null : text(value, field, limit);
    }

    static String normalized(String value, String field, int limit) {
        return text(value, field, limit).toLowerCase(Locale.ROOT);
    }

    static String passwordHash(String hash) {
        if (hash == null || !BCRYPT_HASH.matcher(hash).matches()) {
            throw new IllegalArgumentException("A jBCrypt password hash is required");
        }
        return hash;
    }
}
