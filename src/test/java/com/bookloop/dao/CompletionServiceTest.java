package com.bookloop.dao;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.bookloop.export.SnapshotExporter;
import com.bookloop.model.Administrator;
import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.FlagStatus;
import com.bookloop.model.ListingFlag;
import com.bookloop.model.Member;
import com.bookloop.model.Notification;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.University;
import com.bookloop.model.Visibility;
import com.bookloop.model.WishlistItem;
import com.bookloop.notification.WishlistObserver;
import com.bookloop.service.AdminService;
import com.bookloop.service.AuthService;
import com.bookloop.service.ExchangeService;
import com.bookloop.service.FlagService;
import com.bookloop.service.MeetupService;
import com.bookloop.service.ReportService;
import com.bookloop.service.TradeService;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.*;

class CompletionServiceTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));
    private static SessionFactory database;

    private final List<Integer> userIds = new ArrayList<>();
    private final MutableClock clock = new MutableClock();
    private University campusA;
    private University campusB;
    private String suffix;

    @BeforeAll
    static void startTestDatabase() {
        var registry = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.JAKARTA_JDBC_URL, "jdbc:h2:mem:bookloop_completion_test;MODE=MSSQLServer")
                .applySetting(AvailableSettings.JAKARTA_JDBC_DRIVER, "org.h2.Driver")
                .applySetting(AvailableSettings.HBM2DDL_AUTO, "create-only")
                .applySetting("hibernate.hbm2ddl.create_namespaces", true)
                .applySetting("hibernate.hbm2ddl.halt_on_error", true)
                .build();
        try {
            database = HibernateUtil.metadataSources(registry).buildMetadata().buildSessionFactory();
        } catch (RuntimeException | Error failure) {
            StandardServiceRegistryBuilder.destroy(registry);
            throw failure;
        }
    }

    @AfterAll
    static void stopTestDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void setupFixtures() {
        suffix = UUID.randomUUID().toString().replace("-", "");
        database.inTransaction(session -> {
            campusA = new University("Campus A", "a-" + suffix + ".example");
            campusB = new University("Campus B", "b-" + suffix + ".example");
            new UniversityDAO().insert(session, campusA);
            new UniversityDAO().insert(session, campusB);
        });
    }

    @AfterEach
    void cleanFixtures() {
        database.inTransaction(session -> {
            for (String entity : List.of("ListingFlag", "Message", "Meetup", "Exchange", "TradeProposal", "Book",
                    "Notification", "WishlistItem", "User", "University")) {
                session.createMutationQuery("delete from " + entity).executeUpdate();
            }
        });
        userIds.clear();
    }

    // ---- completion ----

    @Test
    void secondConfirmationCompletesOnceAndIsIdempotent() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Book requested = book(owner, "Requested", 50, Visibility.PUBLIC);
        Book offered = book(seeker, "Offered", 30, Visibility.PUBLIC);
        Exchange ex = acceptedWithMeetup(owner, seeker, requested, offered);

        Exchange afterFirst = seeker.exchanges().confirmHandover(ex.getExchangeId(), seeker.id());
        assertEquals(ExchangeStatus.ACTIVE, afterFirst.getStatus());
        assertTrue(afterFirst.isSeekerConfirmed());
        assertEquals(owner.id(), bookOwner(requested.getBookId()));
        assertEquals(BookStatus.RESERVED, bookStatus(requested.getBookId()));
        // repeating the same confirmation is harmless
        seeker.exchanges().confirmHandover(ex.getExchangeId(), seeker.id());
        assertEquals(new BigDecimal("3.00"), trust(owner.id()));

        Exchange done = owner.exchanges().confirmHandover(ex.getExchangeId(), owner.id());
        assertEquals(ExchangeStatus.COMPLETED, done.getStatus());
        assertNotNull(done.getCompletedAt());
        assertEquals(seeker.id(), bookOwner(requested.getBookId()));
        assertEquals(owner.id(), bookOwner(offered.getBookId()));
        for (Book b : List.of(requested, offered)) {
            assertEquals(BookStatus.AVAILABLE, bookStatus(b.getBookId()));
            assertEquals(Visibility.LOBBY, bookVisibility(b.getBookId()));
        }
        assertEquals(new BigDecimal("3.10"), trust(owner.id()));
        assertEquals(new BigDecimal("3.10"), trust(seeker.id()));

        // repeat after completion returns the exchange without changes
        Exchange again = owner.exchanges().confirmHandover(ex.getExchangeId(), owner.id());
        assertEquals(ExchangeStatus.COMPLETED, again.getStatus());
        assertEquals(new BigDecimal("3.10"), trust(owner.id()));
        assertEquals(done.getCompletedAt(), again.getCompletedAt());
    }

    @Test
    void trustIsCappedAtFive() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        setTrust(owner.id(), "4.95");
        setTrust(seeker.id(), "5.00");
        Exchange ex = acceptedWithMeetup(owner, seeker, book(owner, "R", 50, Visibility.LOBBY), book(seeker, "O", 50, Visibility.LOBBY));
        seeker.exchanges().confirmHandover(ex.getExchangeId(), seeker.id());
        owner.exchanges().confirmHandover(ex.getExchangeId(), owner.id());
        assertEquals(new BigDecimal("5.00"), trust(owner.id()));
        assertEquals(new BigDecimal("5.00"), trust(seeker.id()));
    }

    @Test
    void confirmRequiresAcceptedMeetupParticipantAndActiveExchange() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Actor stranger = member("carol", campusA, 100);
        Admin admin = admin();
        Book requested = book(owner, "R", 50, Visibility.PUBLIC);
        Book offered = book(seeker, "O", 50, Visibility.PUBLIC);
        TradeProposal p = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offered.getBookId()));
        Exchange ex = owner.trades().acceptProposal(p.getProposalId(), owner.id());
        int id = ex.getExchangeId();

        assertThrows(IllegalStateException.class, () -> seeker.exchanges().confirmHandover(id, seeker.id()));
        assertThrows(SecurityException.class, () -> stranger.exchanges().confirmHandover(id, stranger.id()));
        assertThrows(SecurityException.class, () -> stranger.exchanges().confirmHandover(id, seeker.id()));

        meetupAccepted(ex, seeker, owner);
        admin.exchanges().freezeExchange(id, admin.id());
        assertThrows(IllegalStateException.class, () -> seeker.exchanges().confirmHandover(id, seeker.id()));
    }

    // ---- admin recovery ----

    @Test
    void freezeThenCancelReversesSettlementOnceAndReleasesBooks() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Admin admin = admin();
        Book requested = book(owner, "R", 50, Visibility.PUBLIC);
        Book offered = book(seeker, "O", 30, Visibility.PUBLIC);
        Exchange ex = acceptedWithMeetup(owner, seeker, requested, offered);
        int id = ex.getExchangeId();
        assertEquals(80, points(seeker.id()));
        assertEquals(120, points(owner.id()));

        assertThrows(IllegalStateException.class, () -> admin.exchanges().cancelExchange(id, admin.id()), "ACTIVE");
        assertThrows(SecurityException.class, () -> seeker.exchanges().freezeExchange(id, seeker.id()));
        admin.exchanges().freezeExchange(id, admin.id());
        assertEquals(ExchangeStatus.FROZEN, status(id));
        assertEquals(1, admin.exchanges().getExchangesByStatus(admin.id(), ExchangeStatus.FROZEN).size());

        admin.exchanges().cancelExchange(id, admin.id());
        assertEquals(ExchangeStatus.CANCELLED, status(id));
        assertEquals(100, points(seeker.id()));
        assertEquals(100, points(owner.id()));
        assertEquals(BookStatus.AVAILABLE, bookStatus(requested.getBookId()));
        assertEquals(BookStatus.AVAILABLE, bookStatus(offered.getBookId()));
        assertEquals(owner.id(), bookOwner(requested.getBookId()));
        assertEquals(seeker.id(), bookOwner(offered.getBookId()));

        assertThrows(IllegalStateException.class, () -> admin.exchanges().cancelExchange(id, admin.id()));
        assertThrows(IllegalStateException.class, () -> admin.exchanges().freezeExchange(id, admin.id()));
        assertEquals(100, points(seeker.id()));
    }

    @Test
    void cancelReversesNegativeSettlementAndNeverTouchesCompleted() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Admin admin = admin();
        Exchange negative = acceptedWithMeetup(owner, seeker, book(owner, "R1", 30, Visibility.PUBLIC), book(seeker, "O1", 50, Visibility.PUBLIC));
        assertEquals(120, points(seeker.id()));
        admin.exchanges().freezeExchange(negative.getExchangeId(), admin.id());
        admin.exchanges().cancelExchange(negative.getExchangeId(), admin.id());
        assertEquals(100, points(seeker.id()));
        assertEquals(100, points(owner.id()));

        Exchange completed = acceptedWithMeetup(owner, seeker, book(owner, "R2", 30, Visibility.PUBLIC), book(seeker, "O2", 30, Visibility.PUBLIC));
        seeker.exchanges().confirmHandover(completed.getExchangeId(), seeker.id());
        owner.exchanges().confirmHandover(completed.getExchangeId(), owner.id());
        assertThrows(IllegalStateException.class, () -> admin.exchanges().cancelExchange(completed.getExchangeId(), admin.id()));
        assertThrows(IllegalStateException.class, () -> admin.exchanges().freezeExchange(completed.getExchangeId(), admin.id()));
        assertEquals(ExchangeStatus.COMPLETED, status(completed.getExchangeId()));
    }

    @Test
    void cancelWithUnderfundedPayerChangesNothing() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Admin admin = admin();
        Book requested = book(owner, "R", 50, Visibility.PUBLIC);
        Exchange ex = acceptedWithMeetup(owner, seeker, requested, book(seeker, "O", 30, Visibility.PUBLIC));
        admin.exchanges().freezeExchange(ex.getExchangeId(), admin.id());
        database.inTransaction(s -> s.find(Member.class, owner.id()).setPoints(5)); // owner spent the points elsewhere

        assertThrows(IllegalStateException.class, () -> admin.exchanges().cancelExchange(ex.getExchangeId(), admin.id()));
        assertEquals(ExchangeStatus.FROZEN, status(ex.getExchangeId()));
        assertEquals(5, points(owner.id()));
        assertEquals(80, points(seeker.id()));
        assertEquals(BookStatus.RESERVED, bookStatus(requested.getBookId()));
    }

    // ---- no-show ----

    @Test
    void overdueUsesAcceptedMeetupDeadline() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Admin admin = admin();
        Exchange ex = acceptedWithMeetup(owner, seeker, book(owner, "R", 50, Visibility.PUBLIC), book(seeker, "O", 50, Visibility.PUBLIC));
        // meetup is two hours after acceptance
        clock.advanceHours(2 + 23);
        assertEquals(0, admin.exchanges().flagOverdueExchanges());
        clock.advanceHours(2);
        assertEquals(1, admin.exchanges().flagOverdueExchanges());
        assertEquals(ExchangeStatus.NO_SHOW, status(ex.getExchangeId()));
        assertEquals(0, admin.exchanges().flagOverdueExchanges());
        assertEquals(BookStatus.RESERVED, bookStatus(ex.getProposal().getRequestedBook().getBookId()));
    }

    @Test
    void overdueFallsBackToAcceptanceTimeAndSkipsConfirmedOrCompleted() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Admin admin = admin();
        // no meetup: accepted-at + 24h
        TradeProposal p = seeker.trades().createProposal(seeker.id(), book(owner, "R", 50, Visibility.PUBLIC).getBookId(),
                List.of(book(seeker, "O", 50, Visibility.PUBLIC).getBookId()));
        Exchange noMeetup = owner.trades().acceptProposal(p.getProposalId(), owner.id());
        Exchange done = acceptedWithMeetup(owner, seeker, book(owner, "R2", 10, Visibility.PUBLIC), book(seeker, "O2", 10, Visibility.PUBLIC));
        seeker.exchanges().confirmHandover(done.getExchangeId(), seeker.id());
        owner.exchanges().confirmHandover(done.getExchangeId(), owner.id());

        clock.advanceHours(23);
        assertEquals(0, admin.exchanges().flagOverdueExchanges());
        clock.advanceHours(30);
        assertEquals(1, admin.exchanges().flagOverdueExchanges());
        assertEquals(ExchangeStatus.NO_SHOW, status(noMeetup.getExchangeId()));
        assertEquals(ExchangeStatus.COMPLETED, status(done.getExchangeId()));
        // NO_SHOW can be cancelled by an admin
        admin.exchanges().cancelExchange(noMeetup.getExchangeId(), admin.id());
        assertEquals(ExchangeStatus.CANCELLED, status(noMeetup.getExchangeId()));
    }

    // ---- flags ----

    @Test
    void flagLifecycle() {
        Actor owner = member("alice", campusA, 100);
        Actor reporter = member("bob", campusA, 100);
        Actor outsider = member("carol", campusB, 100);
        Admin admin = admin();
        Book lobby = book(owner, "Lobby Book", 50, Visibility.LOBBY);

        assertThrows(SecurityException.class, () -> reporter.flags().flagListing(owner.id(), lobby.getBookId(), "wrong actor"));
        assertThrows(IllegalArgumentException.class, () -> owner.flags().flagListing(owner.id(), lobby.getBookId(), "mine"));
        assertThrows(IllegalArgumentException.class, () -> reporter.flags().flagListing(reporter.id(), lobby.getBookId(), "  "));
        assertThrows(IllegalArgumentException.class, () -> reporter.flags().flagListing(reporter.id(), lobby.getBookId(), "x".repeat(256)));
        assertThrows(SecurityException.class, () -> outsider.flags().flagListing(outsider.id(), lobby.getBookId(), "not visible"));

        ListingFlag flag = reporter.flags().flagListing(reporter.id(), lobby.getBookId(), "Wrong condition");
        assertEquals(FlagStatus.PENDING, flag.getStatus());
        assertThrows(IllegalStateException.class, () -> reporter.flags().flagListing(reporter.id(), lobby.getBookId(), "again"));
        assertThrows(SecurityException.class, () -> reporter.flags().getPendingFlags(reporter.id()));

        List<ListingFlag> pending = admin.flags().getPendingFlags(admin.id());
        assertEquals(1, pending.size());
        assertEquals("alice", pending.get(0).getBook().getOwner().getName());
        assertEquals("bob", pending.get(0).getReporter().getName());

        admin.flags().correctListing(flag.getFlagId(), admin.id(), Condition.POOR, 12, "Fixed value");
        Book corrected = database.fromTransaction(s -> s.find(Book.class, lobby.getBookId()));
        assertEquals(Condition.POOR, corrected.getCondition());
        assertEquals(12, corrected.getPointValue());
        assertEquals(FlagStatus.RESOLVED, flagRow(flag.getFlagId()).getStatus());
        assertEquals("Fixed value", flagRow(flag.getFlagId()).getResolution());
        assertThrows(IllegalStateException.class, () -> admin.flags().dismissFlag(flag.getFlagId(), admin.id(), "late"));

        ListingFlag second = reporter.flags().flagListing(reporter.id(), lobby.getBookId(), "Spam");
        admin.flags().removeListing(second.getFlagId(), admin.id(), "Removed");
        assertTrue(Boolean.TRUE.equals(database.fromTransaction(s -> s.find(Book.class, lobby.getBookId()).isDeleted())));
        assertThrows(java.util.NoSuchElementException.class, () -> reporter.flags().flagListing(reporter.id(), lobby.getBookId(), "gone"));

        Book other = book(owner, "Other", 20, Visibility.PUBLIC);
        ListingFlag third = reporter.flags().flagListing(reporter.id(), other.getBookId(), "Fine really");
        admin.flags().dismissFlag(third.getFlagId(), admin.id(), "No issue");
        assertEquals(FlagStatus.DISMISSED, flagRow(third.getFlagId()).getStatus());
        assertEquals(0, admin.flags().getPendingFlags(admin.id()).size());
    }

    @Test
    void reservedListingsCannotBeCorrectedOrRemoved() {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Admin admin = admin();
        Book requested = book(owner, "R", 50, Visibility.PUBLIC);
        acceptedWithMeetup(owner, seeker, requested, book(seeker, "O", 50, Visibility.PUBLIC));
        // a reserved book may still be reported
        ListingFlag flag = seeker.flags().flagListing(seeker.id(), requested.getBookId(), "Looks off");

        assertThrows(IllegalStateException.class, () -> admin.flags().correctListing(flag.getFlagId(), admin.id(), Condition.FAIR, 10, "fix"));
        assertThrows(IllegalStateException.class, () -> admin.flags().removeListing(flag.getFlagId(), admin.id(), "remove"));
        assertEquals(FlagStatus.PENDING, flagRow(flag.getFlagId()).getStatus());
        assertEquals(50, database.fromTransaction(s -> Integer.valueOf(s.find(Book.class, requested.getBookId()).getPointValue())).intValue());
        admin.flags().dismissFlag(flag.getFlagId(), admin.id(), "Dismissed while reserved");
        assertEquals(FlagStatus.DISMISSED, flagRow(flag.getFlagId()).getStatus());
    }

    // ---- administration ----

    @Test
    void suspensionBlocksLoginAndEligibility() {
        Actor member = member("alice", campusA, 100);
        Actor other = member("bob", campusA, 100);
        Admin admin = admin();

        assertThrows(SecurityException.class, () -> member.admin().setSuspended(member.id(), member.id(), true));
        assertThrows(IllegalArgumentException.class, () -> admin.admin().setSuspended(admin.id(), admin.id(), true));
        admin.admin().setSuspended(admin.id(), member.id(), true);

        assertFalse(member.auth().isEligibleMember(member.id()));
        assertThrows(SecurityException.class, () -> member.auth().requireMember(member.id()));
        member.auth().logout();
        assertThrows(SecurityException.class, () -> member.auth().login("alice" + "@" + campusA.getEmailDomain(), PASSWORD));
        assertTrue(admin.admin().getMembers(admin.id()).stream().anyMatch(m -> m.getUserId() == member.id() && m.isSuspended()));

        admin.admin().setSuspended(admin.id(), member.id(), false);
        member.auth().login("alice" + "@" + campusA.getEmailDomain(), PASSWORD);
        assertTrue(other.auth().isEligibleMember(member.id()));
    }

    @Test
    void universityDomainsAreValidatedUniqueAndProtectedWhenReferenced() {
        member("alice", campusA, 100);
        Admin admin = admin();
        String domain = "new-" + suffix + ".example";

        University added = admin.admin().addUniversity(admin.id(), "  New U ", "  " + domain.toUpperCase() + " ");
        assertEquals(domain, added.getEmailDomain());
        assertEquals("New U", added.getName());
        assertThrows(IllegalArgumentException.class, () -> admin.admin().addUniversity(admin.id(), "Dup", domain));
        assertThrows(IllegalArgumentException.class, () -> admin.admin().addUniversity(admin.id(), "Bad", "not a domain"));
        assertTrue(admin.admin().getUniversities(admin.id()).stream().anyMatch(u -> u.getEmailDomain().equals(domain)));

        assertThrows(IllegalStateException.class, () -> admin.admin().removeUniversity(admin.id(), campusA.getUniversityId()));
        admin.admin().removeUniversity(admin.id(), added.getUniversityId());
        assertFalse(admin.admin().getUniversities(admin.id()).stream().anyMatch(u -> u.getEmailDomain().equals(domain)));
    }

    // ---- analytics ----

    @Test
    void analyticsDefinitions() {
        Admin admin = admin();
        assertEquals(0.0, admin.reports().completionRate(admin.id()));
        assertEquals(0, admin.reports().disputes(admin.id()));
        assertTrue(admin.reports().exchangesPerUniversity(admin.id()).isEmpty());

        Actor a1 = member("a1", campusA, 500);
        Actor a2 = member("a2", campusA, 500);
        Actor b1 = member("b1", campusB, 500);
        Exchange same = acceptedWithMeetup(a1, a2, book(a1, "S1", 10, Visibility.PUBLIC), book(a2, "S2", 10, Visibility.PUBLIC));
        a2.exchanges().confirmHandover(same.getExchangeId(), a2.id());
        a1.exchanges().confirmHandover(same.getExchangeId(), a1.id());
        Exchange cross = acceptedWithMeetup(a1, b1, book(a1, "C1", 10, Visibility.PUBLIC), book(b1, "C2", 10, Visibility.PUBLIC));
        admin.exchanges().freezeExchange(cross.getExchangeId(), admin.id());
        Exchange active = acceptedWithMeetup(a2, b1, book(a2, "D1", 10, Visibility.PUBLIC), book(b1, "D2", 10, Visibility.PUBLIC));
        clock.advanceHours(100);
        admin.exchanges().flagOverdueExchanges(); // 'active' becomes NO_SHOW, 'cross' stays FROZEN

        assertEquals(ExchangeStatus.NO_SHOW, status(active.getExchangeId()));
        assertEquals(1.0 / 3.0, admin.reports().completionRate(admin.id()), 1e-9);
        assertEquals(2, admin.reports().disputes(admin.id()));
        List<ReportService.UniversityCount> counts = admin.reports().exchangesPerUniversity(admin.id());
        assertEquals(List.of(new ReportService.UniversityCount("Campus A", 3), new ReportService.UniversityCount("Campus B", 2)), counts);
        assertThrows(SecurityException.class, () -> a1.reports().disputes(a1.id()));
    }

    // ---- export ----

    @Test
    void csvExportContainsCompletedExchangesWithEscaping(@TempDir Path dir) throws Exception {
        Actor owner = member("alice", campusA, 100);
        Actor seeker = member("bob", campusA, 100);
        Book requested = book(owner, "Intro, \"Quoted\" Edition", 50, Visibility.PUBLIC);
        Exchange done = acceptedWithMeetup(owner, seeker, requested,
                book(seeker, "Book A", 20, Visibility.PUBLIC), book(seeker, "Café B", 10, Visibility.PUBLIC));
        seeker.exchanges().confirmHandover(done.getExchangeId(), seeker.id());
        owner.exchanges().confirmHandover(done.getExchangeId(), owner.id());
        acceptedWithMeetup(owner, seeker, book(owner, "Pending", 5, Visibility.PUBLIC), book(seeker, "PendingO", 5, Visibility.PUBLIC));

        Path file = dir.resolve("history.csv");
        new SnapshotExporter(database, seeker.auth()).exportHistory(seeker.id(), file);
        byte[] bytes = Files.readAllBytes(file);
        assertEquals((byte) 0xEF, bytes[0]);
        assertEquals((byte) 0xBB, bytes[1]);
        assertEquals((byte) 0xBF, bytes[2]);
        String text = new String(bytes, StandardCharsets.UTF_8).substring(1);
        String[] lines = text.split("\r\n");
        assertEquals(2, lines.length, "header plus the one completed exchange");
        assertEquals("exchange_id,completed_at_utc,your_role,seeker,original_owner,requested_book,requested_points,"
                + "offered_books,offered_points,settlement_points", lines[0]);
        assertTrue(lines[1].startsWith(done.getExchangeId() + ","));
        assertTrue(lines[1].contains(",seeker,bob,alice,\"Intro, \"\"Quoted\"\" Edition\",50,Book A; Café B,30,20"), lines[1]);

        new SnapshotExporter(database, owner.auth()).exportHistory(owner.id(), file);
        assertTrue(Files.readString(file).contains(",original_owner,"));
        assertThrows(SecurityException.class, () -> new SnapshotExporter(database, owner.auth()).exportHistory(seeker.id(), file));
    }

    // ---- phase 1 fix ----

    @Test
    void wishlistObserverSkipsTheListingOwner() {
        Actor owner = member("alice", campusA, 100);
        Actor fan = member("bob", campusA, 100);
        Book listed = book(owner, "Shared Title", 20, Visibility.PUBLIC);
        database.inTransaction(session -> {
            new WishlistDAO().insert(session, new WishlistItem(session.find(Member.class, owner.id()), "shared title", null));
            new WishlistDAO().insert(session, new WishlistItem(session.find(Member.class, fan.id()), "Shared Title", null));
            new WishlistObserver().onBookListed(session, session.find(Book.class, listed.getBookId()), LocalDateTime.now(ZoneOffset.UTC));
        });
        List<Notification> ownerNotes = database.fromTransaction(s -> new NotificationDAO().findByUser(s, owner.id()));
        List<Notification> fanNotes = database.fromTransaction(s -> new NotificationDAO().findByUser(s, fan.id()));
        assertTrue(ownerNotes.isEmpty());
        assertEquals(1, fanNotes.size());
    }

    // ---- fixtures ----

    private Actor member(String name, University university, int points) {
        Member stored = database.fromTransaction(session -> {
            Member m = new Member(name, name + "@" + university.getEmailDomain(), HASH,
                    session.getReference(University.class, university.getUniversityId()));
            m.setVerified(true);
            m.setPoints(points);
            new UserDAO().insert(session, m);
            return m;
        });
        userIds.add(stored.getUserId());
        AuthService auth = newAuth();
        auth.login(stored.getEmail(), PASSWORD);
        return new Actor(stored.getUserId(), auth);
    }

    private Admin admin() {
        Administrator stored = database.fromTransaction(session -> {
            Administrator a = new Administrator("admin", "admin-" + suffix + "@root.example", HASH);
            new UserDAO().insert(session, a);
            return a;
        });
        userIds.add(stored.getUserId());
        AuthService auth = newAuth();
        auth.login(stored.getEmail(), PASSWORD);
        return new Admin(stored.getUserId(), auth);
    }

    private AuthService newAuth() {
        return new AuthService(database, (address, code) -> {
            throw new AssertionError("Test fixtures should not send email");
        }, Clock.systemUTC());
    }

    private Book book(Actor owner, String title, int points, Visibility visibility) {
        return database.fromTransaction(session -> {
            Book book = new Book(session.find(Member.class, owner.id()), title, "Author", "Computing", Condition.GOOD, points, visibility);
            new BookDAO().insert(session, book);
            return book;
        });
    }

    private Exchange acceptedWithMeetup(Actor owner, Actor seeker, Book requested, Book... offered) {
        List<Integer> ids = new ArrayList<>();
        for (Book b : offered) {
            ids.add(b.getBookId());
        }
        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), ids);
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());
        meetupAccepted(exchange, seeker, owner);
        return exchange;
    }

    private void meetupAccepted(Exchange exchange, Actor proposer, Actor responder) {
        var meetup = proposer.meetups().proposeMeetup(exchange.getExchangeId(), proposer.id(), "Library",
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).plusHours(2));
        responder.meetups().respondToMeetup(meetup.getMeetupId(), responder.id(), com.bookloop.model.MeetupStatus.ACCEPTED);
    }

    private int points(int userId) {
        return database.fromTransaction(s -> s.find(Member.class, userId).getPoints());
    }

    private BigDecimal trust(int userId) {
        return database.fromTransaction(s -> s.find(Member.class, userId).getTrustRating());
    }

    private void setTrust(int userId, String value) {
        database.inTransaction(s -> s.find(Member.class, userId).setTrustRating(new BigDecimal(value)));
    }

    private BookStatus bookStatus(int bookId) {
        return database.fromTransaction(s -> s.find(Book.class, bookId).getStatus());
    }

    private Visibility bookVisibility(int bookId) {
        return database.fromTransaction(s -> s.find(Book.class, bookId).getVisibility());
    }

    private int bookOwner(int bookId) {
        return database.fromTransaction(s -> s.find(Book.class, bookId).getOwner().getUserId());
    }

    private ExchangeStatus status(int exchangeId) {
        return database.fromTransaction(s -> s.find(Exchange.class, exchangeId).getStatus());
    }

    private ListingFlag flagRow(int flagId) {
        return database.fromTransaction(s -> s.find(ListingFlag.class, flagId));
    }

    private class Actor {
        private final int id;
        private final AuthService auth;
        private final TradeService trades;
        private final ExchangeService exchanges;
        private final MeetupService meetups;
        private final FlagService flags;
        private final AdminService admin;
        private final ReportService reports;

        Actor(int id, AuthService auth) {
            this.id = id;
            this.auth = auth;
            trades = new TradeService(database, auth, clock);
            exchanges = new ExchangeService(database, auth, clock);
            meetups = new MeetupService(database, auth, clock);
            flags = new FlagService(database, auth);
            admin = new AdminService(database, auth);
            reports = new ReportService(database, auth);
        }

        int id() { return id; }
        AuthService auth() { return auth; }
        TradeService trades() { return trades; }
        ExchangeService exchanges() { return exchanges; }
        MeetupService meetups() { return meetups; }
        FlagService flags() { return flags; }
        AdminService admin() { return admin; }
        ReportService reports() { return reports; }
    }

    private class Admin extends Actor {
        Admin(int id, AuthService auth) {
            super(id, auth);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.now();

        void advanceHours(long hours) {
            now = now.plusSeconds(hours * 3600);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
