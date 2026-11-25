package com.bookloop.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

record Registration(String name, String email, String password, String city, String area) {
    private static final Pattern EMAIL = Pattern.compile(
            "[a-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[a-z0-9!#$%&'*+/=?^_`{|}~-]+)*"
                    + "@[a-z0-9]+(?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9]+(?:[a-z0-9-]*[a-z0-9])?)+");

    static Registration validate(String name, String email, String password, String confirmation,
                                 String city, String area) {
        String validName = required(name, "Name", 80);
        String validEmail = normalizeEmail(email);
        String validCity = required(city, "City", 50);
        String validArea = required(area, "Area", 50);
        if (!validPasswordInput(password) || password.isBlank() || password.length() < 8) {
            throw new IllegalArgumentException("Use at least 8 characters and at most 72 UTF-8 bytes for the password");
        }
        if (!password.equals(confirmation)) {
            throw new IllegalArgumentException("Passwords do not match");
        }
        return new Registration(validName, validEmail, password, validCity, validArea);
    }

    String domain() {
        return email.substring(email.indexOf('@') + 1);
    }

    static String normalizeEmail(String email) {
        String normalized = required(email, "Email", 100).toLowerCase(Locale.ROOT);
        if (normalized.length() > 100 || normalized.indexOf('@') > 64 || !EMAIL.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Enter a valid email address");
        }
        return normalized;
    }

    static boolean validPasswordInput(String password) {
        return password != null && !password.isEmpty()
                && password.indexOf('\0') == -1 && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    private static String required(String value, String field, int maximum) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty() || trimmed.length() > maximum) {
            throw new IllegalArgumentException(field + " must contain 1 to " + maximum + " characters");
        }
        return trimmed;
    }

    @Override
    public String toString() {
        return "Registration[" + email + "]";
    }
}
