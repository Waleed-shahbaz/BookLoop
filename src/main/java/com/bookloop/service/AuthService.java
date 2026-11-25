package com.bookloop.service;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.NoSuchElementException;
import java.util.Objects;

import com.bookloop.dao.UniversityDAO;
import com.bookloop.dao.UserDAO;
import com.bookloop.model.Administrator;
import com.bookloop.model.Member;
import com.bookloop.model.University;
import com.bookloop.model.User;
import com.bookloop.model.UserRole;
import com.bookloop.model.Visibility;
import com.bookloop.notification.VerificationEmailSender;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.exception.ConstraintViolationException;
import org.mindrot.jbcrypt.BCrypt;

public final class AuthService {
    private static final int INITIAL_POINTS = 100;
    private static final String INVALID_LOGIN = "Invalid email or password";
    private static final String DUMMY_HASH = BCrypt.hashpw("bookloop-unused-login-input", BCrypt.gensalt());

    private final SessionFactory factory;
    private final VerificationEmailSender emailSender;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final UserDAO users = new UserDAO();
    private final UniversityDAO universities = new UniversityDAO();
    private Integer currentUserId;
    private Integer pendingMemberId;

    public AuthService(SessionFactory factory, VerificationEmailSender emailSender, Clock clock) {
        this.factory = Objects.requireNonNull(factory);
        this.emailSender = Objects.requireNonNull(emailSender);
        this.clock = Objects.requireNonNull(clock);
    }

    public record Delivery(String email, boolean sent) {
    }

    public record AccountView(int userId, UserRole role, String name, String email,
                              String university, int points, BigDecimal trustRating) {
    }

    public synchronized Delivery register(String name, String email, String password, String confirmation,
                                          String city, String area) {
        requireSignedOut();
        Registration registration = Registration.validate(name, email, password, confirmation, city, area);
        String passwordHash = BCrypt.hashpw(registration.password(), BCrypt.gensalt());
        IssuedCode issued;
        try {
            issued = factory.fromTransaction(session -> {
                University university = universities.findByDomain(session, registration.domain())
                        .orElseThrow(() -> new IllegalArgumentException("This university email domain is not registered"));
                if (users.findByEmail(session, registration.email()).isPresent()) {
                    throw duplicateEmail();
                }
                Member member = new Member(registration.name(), registration.email(), passwordHash, university);
                member.setCity(registration.city());
                member.setArea(registration.area());
                String code = issueCode(member, null, nowUtc());
                users.insert(session, member);
                return new IssuedCode(member.getUserId(), member.getEmail(), code);
            });
        } catch (ConstraintViolationException race) {
            int error = race.getSQLException().getErrorCode();
            if (error == 2601 || error == 2627) {
                throw duplicateEmail();
            }
            throw race;
        }
        pendingMemberId = issued.memberId();
        return deliver(issued);
    }

    public synchronized String beginVerification(String email, String password) {
        requireSignedOut();
        pendingMemberId = null;
        User user = factory.fromTransaction(session -> credentials(session, email, password));
        if (!(user instanceof Member) || user.isVerified() || user.isSuspended()) {
            throw new SecurityException("Only an active account awaiting verification can continue here");
        }
        pendingMemberId = user.getUserId();
        return user.getEmail();
    }

    public synchronized Delivery resendCode() {
        int id = requirePendingMember();
        IssuedCode issued = factory.fromTransaction(session -> {
            Member member = pendingMemberForUpdate(session, id);
            LocalDateTime now = nowUtc();
            LocalDateTime expiry = member.getVerificationExpiry();
            if (expiry != null && now.isBefore(expiry.minus(VerificationChallenge.LIFETIME)
                    .plus(VerificationChallenge.RESEND_COOLDOWN))) {
                throw new IllegalStateException("Wait 60 seconds after the last request before resending");
            }
            VerificationChallenge previous = VerificationChallenge.read(member.getVerificationCodeHash());
            return new IssuedCode(id, member.getEmail(), issueCode(member, previous, now));
        });
        return deliver(issued);
    }

    public synchronized void verifyCode(String code) {
        int id = requirePendingMember();
        String normalized = code == null ? "" : code.strip();
        if (!normalized.matches("[0-9]{6}")) {
            throw new IllegalArgumentException("Enter the six-digit verification code");
        }

        // Throw after the transaction so an incorrect attempt is recorded durably.
        String failure = factory.fromTransaction(session -> {
            Member member = pendingMemberForUpdate(session, id);
            VerificationChallenge challenge = VerificationChallenge.read(member.getVerificationCodeHash());
            LocalDateTime expiry = member.getVerificationExpiry();
            if (challenge == null || expiry == null || !nowUtc().isBefore(expiry)) {
                return "This code has expired. Request a new code";
            }
            if (challenge.locked()) {
                return "Too many incorrect attempts. Request a new code";
            }
            if (!challenge.matches(normalized)) {
                VerificationChallenge updated = challenge.afterFailure();
                member.setVerificationChallenge(updated.storedValue(), expiry);
                return updated.locked() ? "Too many incorrect attempts. Request a new code" : "Incorrect verification code";
            }
            member.setVerified(true);
            member.setPoints(INITIAL_POINTS);
            member.clearVerificationChallenge();
            return null;
        });
        if (failure != null) {
            throw new IllegalArgumentException(failure);
        }
        pendingMemberId = null;
    }

    public synchronized AccountView login(String email, String password) {
        requireSignedOut();
        AccountView account = factory.fromTransaction(session -> {
            User user = credentials(session, email, password);
            if (user.isSuspended()) {
                throw new SecurityException("This account is suspended");
            }
            if (!user.isVerified()) {
                throw new IllegalStateException("Verify your email before signing in");
            }
            if (user instanceof Member member) {
                return new AccountView(user.getUserId(), user.getRole(), user.getName(), user.getEmail(),
                        member.getUniversity().getName(), member.getPoints(), member.getTrustRating());
            }
            return new AccountView(user.getUserId(), user.getRole(), user.getName(), user.getEmail(), null, 0, null);
        });
        pendingMemberId = null;
        currentUserId = account.userId();
        return account;
    }

    public synchronized void logout() {
        currentUserId = null;
        pendingMemberId = null;
    }

    public synchronized void cancelVerification() {
        pendingMemberId = null;
    }

    public synchronized User getCurrentUser() {
        if (currentUserId == null) {
            throw new SecurityException("Sign in to continue");
        }
        User user = getUserById(currentUserId);
        if (!user.isVerified() || user.isSuspended()) {
            logout();
            throw new SecurityException("This account can no longer access protected features");
        }
        return user;
    }

    /** Internal lookup for service code. Never present this entity directly in the UI. */
    public User getUserById(int userId) {
        return factory.fromTransaction(session -> {
            User user = users.getById(session, userId);
            if (user instanceof Member member) {
                Hibernate.initialize(member.getUniversity());
            }
            return user;
        });
    }

    public int getPointBalance(int userId) {
        return requireMember(userId).getPoints();
    }

    /** Internal eligibility lookup; the actor guard is requireMember. */
    public boolean isEligibleMember(int userId) {
        try {
            User user = getUserById(userId);
            return eligibleMember(user);
        } catch (NoSuchElementException absent) {
            return false;
        }
    }

    public Member requireMember(int actorId) {
        User user = requireActor(actorId);
        if (!(user instanceof Member member)) {
            throw new SecurityException("A member account is required");
        }
        return member;
    }

    public Administrator requireAdministrator(int actorId) {
        User user = requireActor(actorId);
        if (!(user instanceof Administrator administrator)) {
            throw new SecurityException("An administrator account is required");
        }
        return administrator;
    }

    public boolean canViewListing(int actorId, Visibility visibility, int ownerUniversityId) {
        Member member = requireMember(actorId);
        if (visibility == null) {
            throw new IllegalArgumentException("Listing visibility is required");
        }
        return isVisibleTo(member, visibility, ownerUniversityId);
    }

    public static boolean isVisibleTo(Member member, Visibility visibility, int ownerUniversityId) {
        return eligibleMember(member) && (visibility == Visibility.PUBLIC
                || (visibility == Visibility.LOBBY && member.getUniversity().getUniversityId() == ownerUniversityId));
    }

    Member requireMember(Session session) {
        return requireMember(session, currentMemberId(), false);
    }

    Member requireMember(Session session, int actorId, boolean forUpdate) {
        if (currentMemberId() != actorId) {
            throw new SecurityException("This action is limited to the signed-in account");
        }
        User actor = forUpdate ? users.getByIdForUpdate(session, actorId) : users.getById(session, actorId);
        if (!eligibleMember(actor)) {
            throw new SecurityException("An eligible member account is required");
        }
        return (Member) actor;
    }

    private static boolean eligibleMember(User user) {
        return user instanceof Member && user.isVerified() && !user.isSuspended();
    }

    private synchronized int currentMemberId() {
        if (currentUserId == null) {
            throw new SecurityException("Sign in to continue");
        }
        return currentUserId;
    }

    private User requireActor(int actorId) {
        User current = getCurrentUser();
        if (current.getUserId() != actorId) {
            throw new SecurityException("This action is limited to the signed-in account");
        }
        return current;
    }

    private User credentials(Session session, String email, String password) {
        String normalized;
        try {
            normalized = Registration.normalizeEmail(email);
        } catch (IllegalArgumentException invalidEmail) {
            throw new SecurityException(INVALID_LOGIN);
        }
        if (!Registration.validPasswordInput(password)) {
            throw new SecurityException(INVALID_LOGIN);
        }
        User user = users.findByEmail(session, normalized).orElse(null);
        boolean matches = BCrypt.checkpw(password, user == null ? DUMMY_HASH : user.getPasswordHash());
        if (user == null || !matches) {
            throw new SecurityException(INVALID_LOGIN);
        }
        return user;
    }

    private Member pendingMemberForUpdate(Session session, int id) {
        User user = users.getByIdForUpdate(session, id);
        if (!(user instanceof Member member) || user.isSuspended()) {
            throw new SecurityException("This account cannot be verified");
        }
        if (member.isVerified()) {
            throw new IllegalStateException("This account is already verified");
        }
        return member;
    }

    private int requirePendingMember() {
        requireSignedOut();
        if (pendingMemberId == null) {
            throw new SecurityException("Enter your account credentials to continue verification");
        }
        return pendingMemberId;
    }

    private void requireSignedOut() {
        if (currentUserId != null) {
            throw new IllegalStateException("Sign out before changing accounts");
        }
    }

    private String issueCode(Member member, VerificationChallenge previous, LocalDateTime now) {
        String code = VerificationChallenge.newCode(random, previous);
        member.setVerificationChallenge(VerificationChallenge.hashCode(code).storedValue(),
                now.plus(VerificationChallenge.LIFETIME));
        return code;
    }

    private Delivery deliver(IssuedCode issued) {
        try {
            emailSender.sendCode(issued.email(), issued.code());
            return new Delivery(issued.email(), true);
        } catch (VerificationEmailSender.DeliveryException failure) {
            return new Delivery(issued.email(), false);
        }
    }

    private LocalDateTime nowUtc() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static IllegalArgumentException duplicateEmail() {
        return new IllegalArgumentException("An account already exists for this email. Sign in or continue verification");
    }

    private record IssuedCode(int memberId, String email, String code) {
        @Override
        public String toString() {
            return "IssuedCode[" + memberId + "]";
        }
    }
}
