package com.bookloop.dao;

import java.io.Console;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Supplier;

import com.bookloop.model.Administrator;
import com.bookloop.model.University;
import com.bookloop.model.User;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.mindrot.jbcrypt.BCrypt;

public final class DatabaseSeeder {
    private DatabaseSeeder() {
    }

    public static void main(String[] args) {
        String universityName = requiredEnv("BOOKLOOP_SEED_UNIVERSITY_NAME");
        String universityDomain = requiredEnv("BOOKLOOP_SEED_UNIVERSITY_DOMAIN");
        String adminName = requiredEnv("BOOKLOOP_SEED_ADMIN_NAME");
        String adminEmail = requiredEnv("BOOKLOOP_SEED_ADMIN_EMAIL");

        try (SessionFactory factory = HibernateUtil.buildSessionFactory()) {
            factory.inTransaction(session -> seed(session, universityName, universityDomain, adminName, adminEmail,
                    DatabaseSeeder::password));
        }
        System.out.println("BookLoop university and administrator are configured.");
    }

    static void seed(Session session, String universityName, String universityDomain, String adminName,
                     String adminEmail, Supplier<String> passwordProvider) {
        University university = new University(universityName, universityDomain);
        UniversityDAO universityDao = new UniversityDAO();
        if (universityDao.findByDomain(session, university.getEmailDomain()).isEmpty()) {
            universityDao.insert(session, university);
        }

        UserDAO userDao = new UserDAO();
        Optional<User> existing = userDao.findByEmail(session, adminEmail);
        if (existing.isPresent()) {
            if (!(existing.get() instanceof Administrator)) {
                throw new IllegalStateException("Administrator seed email already belongs to a member");
            }
            return;
        }
        String password = passwordProvider.get();
        if (password == null || password.isBlank() || password.length() < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Seed password must contain at least 12 characters and at most 72 UTF-8 bytes");
        }
        String hash = BCrypt.hashpw(password, BCrypt.gensalt());
        userDao.insert(session, new Administrator(adminName, adminEmail, hash));
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Set " + name + " before running the seed");
        }
        return value;
    }

    private static String password() {
        String configured = System.getenv("BOOKLOOP_SEED_ADMIN_PASSWORD");
        if (configured != null) {
            return configured;
        }

        Console console = System.console();
        if (console == null) {
            throw new IllegalStateException("Set BOOKLOOP_SEED_ADMIN_PASSWORD in the process environment");
        }
        char[] input = console.readPassword("BookLoop administrator password: ");
        if (input == null) {
            throw new IllegalStateException("No administrator password was supplied");
        }
        try {
            return new String(input);
        } finally {
            Arrays.fill(input, '\0');
        }
    }
}
