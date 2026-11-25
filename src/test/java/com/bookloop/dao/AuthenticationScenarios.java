package com.bookloop.dao;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.bookloop.model.Member;
import com.bookloop.model.University;
import com.bookloop.model.UserRole;
import com.bookloop.model.Visibility;
import com.bookloop.notification.VerificationEmailSender;
import com.bookloop.service.AuthService;
import org.hibernate.SessionFactory;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.*;

abstract class AuthenticationScenarios {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private final List<Integer> universityIds = new ArrayList<>();
    private CapturingMailer mail;
    private TestClock clock;
    private AuthService auth;
    private String domain;
    private String email;

    protected abstract SessionFactory factory();

    @BeforeEach
    void setupAccountFixtures() {
        mail = new CapturingMailer();
        clock = new TestClock();
        auth = new AuthService(factory(), mail, clock);
        domain = "auth-" + UUID.randomUUID().toString().replace("-", "") + ".example";
        email = "reader@" + domain;
    }

    @AfterEach
    void cleanGeneratedRows() {
        if (email == null) {
            return;
        }
        factory().inTransaction(session -> {
            for (String address : List.of(email, "admin@" + domain)) {
                new UserDAO().findByEmail(session, address).ifPresent(session::remove);
            }
            session.flush();
            for (int universityId : universityIds) {
                new UniversityDAO().remove(session, universityId);
            }
        });
    }

    @Test
    void validRegistrationNormalizesAssignsUniversityAndStoresOnlyHashes() {
        int universityId = addCampus(domain);
        assertTrue(auth.register(" Reader ", " " + email.toUpperCase(Locale.ROOT) + " ",
                PASSWORD, PASSWORD, " Lahore ", " Gulberg ").sent());
        Member member = readMember();
        assertEquals(UserRole.MEMBER, member.getRole());
        assertEquals(universityId, member.getUniversity().getUniversityId());
        assertEquals("Lahore", member.getCity());
        assertEquals("Gulberg", member.getArea());
        assertEquals(email, member.getEmail());
        assertFalse(member.isVerified());
        assertEquals(0, member.getPoints());
        assertTrue(BCrypt.checkpw(PASSWORD, member.getPasswordHash()));
        assertTrue(mail.code.matches("[0-9]{6}"));
        assertTrue(BCrypt.checkpw(mail.code, member.getVerificationCodeHash().split(":")[0]));
        assertEquals(LocalDateTime.ofInstant(clock.instant().plusSeconds(600), ZoneOffset.UTC),
                member.getVerificationExpiry());
    }

    @Test
    void rejectsUnsupportedMalformedIncompleteOrMismatchedRegistration() {
        assertThrows(IllegalArgumentException.class, this::register);
        assertThrows(IllegalArgumentException.class, () -> auth.register("Reader", "reader@@example",
                PASSWORD, PASSWORD, "Lahore", "Gulberg"));
        assertThrows(IllegalArgumentException.class, () -> auth.register(" ", email,
                PASSWORD, PASSWORD, "Lahore", "Gulberg"));
        assertThrows(IllegalArgumentException.class, () -> auth.register("Reader", email,
                PASSWORD, PASSWORD, "Lahore", " "));
        assertThrows(IllegalArgumentException.class, () -> auth.register("Reader", email,
                PASSWORD, PASSWORD + "different", "Lahore", "Gulberg"));
        assertEquals(0, mail.sent);
    }

    @Test
    void duplicateEmailAndFailedDeliveryKeepTheOriginalAccount() {
        addCampus(domain);
        mail.fail = true;
        assertFalse(register().sent());
        int id = readMember().getUserId();
        assertThrows(IllegalArgumentException.class, this::register);
        assertEquals(id, readMember().getUserId());
        assertFalse(readMember().isVerified());

        AuthService restarted = new AuthService(factory(), mail, clock);
        assertEquals(email, restarted.beginVerification(email, PASSWORD));
        clock.advance(Duration.ofMinutes(1));
        mail.fail = false;
        assertTrue(restarted.resendCode().sent());
        restarted.verifyCode(mail.code);
        assertEquals(id, readMember().getUserId());
    }

    @Test
    void databaseRejectsDuplicateEmailDuringInsert() {
        int campusId = addCampus(domain);
        register();
        int originalId = readMember().getUserId();
        assertThrows(ConstraintViolationException.class, () -> factory().inTransaction(session -> {
            University campus = new UniversityDAO().getById(session, campusId);
            new UserDAO().insert(session, new Member("Duplicate", email, BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4)), campus));
            session.flush();
        }));
        assertEquals(originalId, readMember().getUserId());
    }

    @Test
    void verificationCommitsPointsAndClearsChallengeExactlyOnce() {
        addCampus(domain);
        register();
        String code = mail.code;

        AuthService secondClient = new AuthService(factory(), mail, clock);
        secondClient.beginVerification(email, PASSWORD);
        auth.verifyCode(code);

        Member verified = readMember();
        assertTrue(verified.isVerified());
        assertEquals(100, verified.getPoints());
        assertNull(verified.getVerificationCodeHash());
        assertNull(verified.getVerificationExpiry());
        assertThrows(SecurityException.class, () -> auth.verifyCode(code));
        assertThrows(IllegalStateException.class, () -> secondClient.verifyCode(code));
        assertEquals(100, readMember().getPoints());
    }

    @Test
    void wrongCodeLimitSurvivesServiceRestartAndResendRotatesTheCode() {
        addCampus(domain);
        register();
        String first = mail.code;
        assertThrows(IllegalStateException.class, auth::resendCode);
        String wrong = differentCode(first);
        for (int i = 0; i < 5; i++) {
            assertThrows(IllegalArgumentException.class, () -> auth.verifyCode(wrong));
        }
        AuthService restarted = new AuthService(factory(), mail, clock);
        restarted.beginVerification(email, PASSWORD);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> restarted.verifyCode(first))
                .getMessage().contains("Too many"));
        clock.advance(Duration.ofMinutes(1));
        restarted.resendCode();
        assertFalse(first.equals(mail.code));
        assertThrows(IllegalArgumentException.class, () -> restarted.verifyCode(first));
        restarted.verifyCode(mail.code);
        assertTrue(readMember().isVerified());
    }

    @Test
    void codeExpiresAtTenMinutes() {
        addCampus(domain);
        register();
        clock.advance(Duration.ofMinutes(10));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> auth.verifyCode(mail.code))
                .getMessage().contains("expired"));
        assertEquals(0, readMember().getPoints());
        assertFalse(readMember().isVerified());
    }

    @Test
    void loginRejectsInvalidUnverifiedAndSuspendedAccounts() {
        addCampus(domain);
        register();
        assertThrows(IllegalStateException.class, () -> auth.login(email, PASSWORD));
        String wrong = assertThrows(SecurityException.class, () -> auth.login(email, "wrongPassword")).getMessage();
        String absent = assertThrows(SecurityException.class,
                () -> auth.login("unknown@" + domain, PASSWORD)).getMessage();
        assertEquals(wrong, absent);
        auth.verifyCode(mail.code);
        setSuspended(readMember().getUserId());
        assertThrows(SecurityException.class, () -> auth.login(email, PASSWORD));
        assertThrows(SecurityException.class, auth::getCurrentUser);
    }

    @Test
    void memberViewAndMarketplaceGuardRefreshEligibilityAndScope() {
        int campus = addCampus(domain);
        int otherCampus = addCampus("other-" + domain);
        register();
        int id = readMember().getUserId();
        assertFalse(auth.isEligibleMember(id));
        assertThrows(SecurityException.class, () -> auth.canViewListing(id, Visibility.PUBLIC, campus));
        auth.verifyCode(mail.code);
        var account = auth.login(email, PASSWORD);
        assertEquals(UserRole.MEMBER, account.role());
        assertEquals("Test University", account.university());
        assertEquals(100, account.points());
        assertEquals(id, auth.getCurrentUser().getUserId());
        assertEquals(100, auth.getPointBalance(id));
        assertThrows(SecurityException.class, () -> auth.requireAdministrator(id));
        assertThrows(SecurityException.class, () -> auth.requireMember(id + 1));
        assertTrue(auth.canViewListing(id, Visibility.LOBBY, campus));
        assertFalse(auth.canViewListing(id, Visibility.LOBBY, otherCampus));
        assertTrue(auth.canViewListing(id, Visibility.PUBLIC, otherCampus));

        auth.logout();
        assertThrows(SecurityException.class, auth::getCurrentUser);
        auth.login(email, PASSWORD);
        setSuspended(id);
        assertFalse(auth.isEligibleMember(id));
        assertThrows(SecurityException.class, () -> auth.canViewListing(id, Visibility.PUBLIC, campus));
    }

    @Test
    void repeatableSeederAndAdministratorRoutingUseExistingRole() {
        String adminEmail = "admin@" + domain;
        factory().inTransaction(session -> DatabaseSeeder.seed(session, "Seed University", domain,
                "Seed administrator", adminEmail, () -> PASSWORD));
        universityIds.add(factory().fromTransaction(session ->
                new UniversityDAO().findByDomain(session, domain).orElseThrow().getUniversityId()));
        factory().inTransaction(session -> DatabaseSeeder.seed(session, "Ignored update", domain,
                "Ignored update", adminEmail, () -> {
                    throw new AssertionError("An existing administrator should not request a password");
                }));
        var account = auth.login(adminEmail, PASSWORD);
        assertEquals(UserRole.ADMIN, account.role());
        assertEquals("Seed administrator", account.name());
        assertEquals(account.userId(), auth.requireAdministrator(account.userId()).getUserId());
        assertTrue(BCrypt.checkpw(PASSWORD, auth.getUserById(account.userId()).getPasswordHash()));
        assertFalse(auth.isEligibleMember(account.userId()));
        assertThrows(SecurityException.class, () -> auth.requireMember(account.userId()));
        auth.logout();
        assertThrows(SecurityException.class, auth::getCurrentUser);
    }

    @Test
    void verificationFieldsRollBackTogetherWhenTransactionFails() {
        addCampus(domain);
        register();
        int id = readMember().getUserId();
        assertThrows(IllegalStateException.class, () -> factory().inTransaction(session -> {
            Member member = (Member) new UserDAO().getByIdForUpdate(session, id);
            member.setVerified(true);
            member.setPoints(100);
            member.clearVerificationChallenge();
            session.flush();
            throw new IllegalStateException("Exercise transaction rollback");
        }));
        Member afterRollback = readMember();
        assertFalse(afterRollback.isVerified());
        assertEquals(0, afterRollback.getPoints());
        assertNotNull(afterRollback.getVerificationCodeHash());
        assertNotNull(afterRollback.getVerificationExpiry());
        auth.verifyCode(mail.code);
        assertTrue(readMember().isVerified());
    }

    private int addCampus(String domain) {
        int id = factory().fromTransaction(session -> {
            University university = new University("Test University", domain);
            new UniversityDAO().insert(session, university);
            return university.getUniversityId();
        });
        universityIds.add(id);
        return id;
    }

    private AuthService.Delivery register() {
        return auth.register("Reader", email, PASSWORD, PASSWORD, "Lahore", "Gulberg");
    }

    private Member readMember() {
        int id = factory().fromTransaction(session -> new UserDAO().findByEmail(session, email)
                .orElseThrow().getUserId());
        return assertInstanceOf(Member.class, auth.getUserById(id));
    }

    private void setSuspended(int id) {
        factory().inTransaction(session -> new UserDAO().getByIdForUpdate(session, id).setSuspended(true));
    }

    private static String differentCode(String code) {
        char first = code.charAt(0) == '1' ? '2' : '1';
        return first + code.substring(1);
    }

    private static final class CapturingMailer implements VerificationEmailSender {
        private String code;
        private int sent;
        private boolean fail;

        @Override
        public void sendCode(String email, String code) throws DeliveryException {
            if (fail) {
                throw new DeliveryException("Simulated mail outage");
            }
            this.code = code;
            sent++;
        }
    }

    private static final class TestClock extends Clock {
        private Instant instant = Instant.parse("2026-11-24T13:00:00Z");

        void advance(Duration amount) {
            instant = instant.plus(amount);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }
    }
}
