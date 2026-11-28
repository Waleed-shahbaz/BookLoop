package com.bookloop.dao;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.bookloop.export.SnapshotExporter;
import com.bookloop.model.Administrator;
import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.Meetup;
import com.bookloop.model.MeetupStatus;
import com.bookloop.model.Member;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.University;
import com.bookloop.model.Visibility;
import com.bookloop.service.AuthService;
import com.bookloop.service.ExchangeService;
import com.bookloop.service.MeetupService;
import com.bookloop.service.ReportService;
import com.bookloop.service.TradeService;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 3 gate on SQL Server. Fixtures are unique per run and only their own rows are removed. */
class SqlServerCompletionIT {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));
    private static SessionFactory factory;

    private final List<Integer> userIds = new ArrayList<>();
    private final List<Integer> universityIds = new ArrayList<>();
    private University campusA;
    private University campusB;
    private String suffix;
    /** Fixtures trade three days in the past so their handover deadline has really expired. */
    private final Clock past = Clock.fixed(Instant.now().minusSeconds(3 * 86400), ZoneOffset.UTC);

    @BeforeAll
    static void open() throws Exception {
        factory = SqlServerTestDatabase.open();
    }

    @AfterAll
    static void close() {
        if (factory != null) {
            factory.close();
        }
    }

    @BeforeEach
    void prepareCampuses() {
        suffix = UUID.randomUUID().toString().replace("-", "");
        factory.inTransaction(session -> {
            campusA = new University("P3 Campus A " + suffix, "p3a-" + suffix + ".example");
            campusB = new University("P3 Campus B " + suffix, "p3b-" + suffix + ".example");
            new UniversityDAO().insert(session, campusA);
            new UniversityDAO().insert(session, campusB);
            universityIds.add(campusA.getUniversityId());
            universityIds.add(campusB.getUniversityId());
        });
    }

    @AfterEach
    void cleanFixtures() {
        factory.inTransaction(session -> {
            if (!userIds.isEmpty()) {
                session.createMutationQuery("delete from ListingFlag f where f.reporter.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Message m where m.sender.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Meetup m where m.proposer.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Exchange e where e.proposal.seeker.userId in :ids or e.proposal.originalOwner.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from TradeProposal p where p.seeker.userId in :ids or p.originalOwner.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Book b where b.owner.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from User u where u.userId in :ids").setParameterList("ids", userIds).executeUpdate();
            }
            if (!universityIds.isEmpty()) {
                session.createMutationQuery("delete from University u where u.universityId in :ids").setParameterList("ids", universityIds).executeUpdate();
            }
        });
        userIds.clear();
        universityIds.clear();
    }

    @Test
    void concurrentDualConfirmationCompletesExactlyOnce() throws Exception {
        Actor owner = actor("alice", campusA, 100, Clock.systemUTC());
        Actor seeker = actor("bob", campusA, 100, Clock.systemUTC());
        Book requested = book(owner, "P3 Req " + suffix, 50, Visibility.PUBLIC);
        Book offered = book(seeker, "P3 Off " + suffix, 30, Visibility.PUBLIC);
        Exchange ex = acceptedWithMeetup(owner, seeker, requested, offered);

        assertThrows(SecurityException.class, () -> seeker.exchanges().confirmHandover(ex.getExchangeId(), owner.id()));
        assertEquals(ExchangeStatus.ACTIVE, seeker.exchanges().confirmHandover(ex.getExchangeId(), seeker.id()).getStatus());
        assertEquals(owner.id(), bookOwner(requested.getBookId()), "one confirmation must not transfer");

        // the seeker repeats while the owner confirms at the same moment: completion happens exactly once
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Exchange>> results = new ArrayList<>();
        for (Actor a : List.of(seeker, owner)) {
            results.add(pool.submit(() -> {
                go.await();
                return a.exchanges().confirmHandover(ex.getExchangeId(), a.id());
            }));
        }
        go.countDown();
        for (Future<Exchange> f : results) {
            f.get();
        }
        pool.shutdown();
        assertEquals(ExchangeStatus.COMPLETED, status(ex.getExchangeId()));

        assertEquals(seeker.id(), bookOwner(requested.getBookId()));
        assertEquals(owner.id(), bookOwner(offered.getBookId()));
        assertEquals(BookStatus.AVAILABLE, bookStatus(requested.getBookId()));
        assertEquals(new BigDecimal("3.10"), trust(owner.id()));
        assertEquals(new BigDecimal("3.10"), trust(seeker.id()));
    }

    @Test
    void timeoutFreezeAndCancelReverseSettlementEvenWithOtherActiveTrades() {
        Actor owner = actor("alice", campusA, 100, past);
        Actor seeker = actor("bob", campusA, 100, past);
        Actor third = actor("carol", campusA, 100, past);
        Admin admin = admin();
        Exchange overdue = acceptedWithMeetup(owner, seeker, book(owner, "P3 R1 " + suffix, 50, Visibility.PUBLIC),
                book(seeker, "P3 O1 " + suffix, 30, Visibility.PUBLIC));
        // the recipient (owner) also pays 10 in another, still active, trade
        Exchange other = acceptedWithMeetup(third, owner, book(third, "P3 R2 " + suffix, 40, Visibility.PUBLIC),
                book(owner, "P3 O2 " + suffix, 30, Visibility.PUBLIC));
        assertEquals(110, points(owner.id()));

        ExchangeService sweeper = new ExchangeService(factory, admin.auth(), Clock.systemUTC());
        assertTrue(sweeper.flagOverdueExchanges() >= 2);
        assertEquals(ExchangeStatus.NO_SHOW, status(overdue.getExchangeId()));
        assertEquals(ExchangeStatus.NO_SHOW, status(other.getExchangeId()));
        assertEquals(0, sweeper.flagOverdueExchanges(), "second sweep finds nothing new");

        admin.exchanges().freezeExchange(overdue.getExchangeId(), admin.id());
        assertEquals(ExchangeStatus.FROZEN, status(overdue.getExchangeId()));
        admin.exchanges().cancelExchange(overdue.getExchangeId(), admin.id());
        assertEquals(ExchangeStatus.CANCELLED, status(overdue.getExchangeId()));
        assertEquals(90, points(owner.id()));
        assertEquals(100, points(seeker.id()));
        assertEquals(BookStatus.AVAILABLE, bookStatus(overdue.getProposal().getRequestedBook().getBookId()));
        assertThrows(IllegalStateException.class, () -> admin.exchanges().cancelExchange(overdue.getExchangeId(), admin.id()));
        assertEquals(90, points(owner.id()));
    }

    @Test
    void analyticsAndCsvExportOnRealDatabase(@TempDir Path dir) throws Exception {
        Actor a1 = actor("alice", campusA, 200, Clock.systemUTC());
        Actor a2 = actor("bob", campusA, 200, Clock.systemUTC());
        Actor b1 = actor("carol", campusB, 200, Clock.systemUTC());
        Admin admin = admin();
        Exchange same = acceptedWithMeetup(a1, a2, book(a1, "P3 \"Quoted\", Title " + suffix, 50, Visibility.PUBLIC),
                book(a2, "P3 Offer " + suffix, 20, Visibility.PUBLIC));
        a2.exchanges().confirmHandover(same.getExchangeId(), a2.id());
        a1.exchanges().confirmHandover(same.getExchangeId(), a1.id());
        Exchange cross = acceptedWithMeetup(a1, b1, book(a1, "P3 Cross " + suffix, 10, Visibility.PUBLIC),
                book(b1, "P3 Cross2 " + suffix, 10, Visibility.PUBLIC));
        admin.exchanges().freezeExchange(cross.getExchangeId(), admin.id());

        ReportService reports = admin.reports();
        List<ReportService.UniversityCount> counts = reports.exchangesPerUniversity(admin.id());
        assertEquals(2L, counts.stream().filter(c -> c.university().equals(campusA.getName())).findFirst().orElseThrow().exchanges());
        assertEquals(1L, counts.stream().filter(c -> c.university().equals(campusB.getName())).findFirst().orElseThrow().exchanges());
        double rate = reports.completionRate(admin.id());
        assertTrue(rate > 0.0 && rate <= 1.0);
        assertTrue(reports.disputes(admin.id()) >= 1);

        Path file = dir.resolve("history.csv");
        new SnapshotExporter(factory, a2.auth()).exportHistory(a2.id(), file);
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(text.startsWith("﻿exchange_id,completed_at_utc,your_role,"));
        String[] lines = text.substring(1).split("\r\n");
        assertEquals(2, lines.length);
        assertTrue(lines[1].contains(",seeker,bob,alice,\"P3 \"\"Quoted\"\", Title " + suffix + "\",50,P3 Offer " + suffix + ",20,30"), lines[1]);
    }

    // ---- fixtures ----

    private Actor actor(String name, University university, int points, Clock clock) {
        Member stored = factory.fromTransaction(session -> {
            Member m = new Member(name, name + "@" + university.getEmailDomain(), HASH,
                    session.getReference(University.class, university.getUniversityId()));
            m.setVerified(true);
            m.setPoints(points);
            m.setTrustRating(BigDecimal.valueOf(3.00));
            new UserDAO().insert(session, m);
            return m;
        });
        userIds.add(stored.getUserId());
        return new Actor(stored.getUserId(), signedIn(stored.getEmail()), clock);
    }

    private Admin admin() {
        Administrator stored = factory.fromTransaction(session -> {
            Administrator a = new Administrator("admin", "admin-" + suffix + "@root.example", HASH);
            new UserDAO().insert(session, a);
            return a;
        });
        userIds.add(stored.getUserId());
        return new Admin(stored.getUserId(), signedIn(stored.getEmail()), Clock.systemUTC());
    }

    private AuthService signedIn(String email) {
        AuthService auth = new AuthService(factory, (address, code) -> {
            throw new AssertionError("Test fixtures should not send email");
        }, Clock.systemUTC());
        auth.login(email, PASSWORD);
        return auth;
    }

    private Book book(Actor owner, String title, int points, Visibility visibility) {
        return factory.fromTransaction(session -> {
            Book b = new Book(session.find(Member.class, owner.id()), title, "Author", "Computing", Condition.GOOD, points, visibility);
            new BookDAO().insert(session, b);
            return b;
        });
    }

    private Exchange acceptedWithMeetup(Actor owner, Actor seeker, Book requested, Book offered) {
        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offered.getBookId()));
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());
        Meetup meetup = seeker.meetups().proposeMeetup(exchange.getExchangeId(), seeker.id(), "Library",
                LocalDateTime.ofInstant(seeker.clock().instant(), ZoneOffset.UTC).plusHours(2));
        owner.meetups().respondToMeetup(meetup.getMeetupId(), owner.id(), MeetupStatus.ACCEPTED);
        return exchange;
    }

    private int points(int userId) {
        return factory.fromTransaction(s -> s.find(Member.class, userId).getPoints());
    }

    private BigDecimal trust(int userId) {
        return factory.fromTransaction(s -> s.find(Member.class, userId).getTrustRating());
    }

    private BookStatus bookStatus(int bookId) {
        return factory.fromTransaction(s -> s.find(Book.class, bookId).getStatus());
    }

    private int bookOwner(int bookId) {
        return factory.fromTransaction(s -> s.find(Book.class, bookId).getOwner().getUserId());
    }

    private ExchangeStatus status(int exchangeId) {
        return factory.fromTransaction(s -> s.find(Exchange.class, exchangeId).getStatus());
    }

    private class Actor {
        private final int id;
        private final AuthService auth;
        private final Clock clock;
        private final TradeService trades;
        private final ExchangeService exchanges;
        private final MeetupService meetups;
        private final ReportService reports;

        Actor(int id, AuthService auth, Clock clock) {
            this.id = id;
            this.auth = auth;
            this.clock = clock;
            trades = new TradeService(factory, auth, clock);
            exchanges = new ExchangeService(factory, auth, clock);
            meetups = new MeetupService(factory, auth, clock);
            reports = new ReportService(factory, auth);
        }

        int id() { return id; }
        AuthService auth() { return auth; }
        Clock clock() { return clock; }
        TradeService trades() { return trades; }
        ExchangeService exchanges() { return exchanges; }
        MeetupService meetups() { return meetups; }
        ReportService reports() { return reports; }
    }

    private class Admin extends Actor {
        Admin(int id, AuthService auth, Clock clock) {
            super(id, auth, clock);
        }
    }
}
