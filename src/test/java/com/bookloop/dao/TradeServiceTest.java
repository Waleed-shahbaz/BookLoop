package com.bookloop.dao;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.Meetup;
import com.bookloop.model.MeetupStatus;
import com.bookloop.model.Member;
import com.bookloop.model.Message;
import com.bookloop.model.ProposalStatus;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.University;
import com.bookloop.model.Visibility;
import com.bookloop.service.AuthService;
import com.bookloop.service.ExchangeService;
import com.bookloop.service.MeetupService;
import com.bookloop.service.MessageService;
import com.bookloop.service.TradeService;
import org.hibernate.SessionFactory;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.*;

class TradeServiceTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));
    private static SessionFactory database;

    private final List<Integer> userIds = new ArrayList<>();
    private final List<Integer> universityIds = new ArrayList<>();
    private University campusA;
    private University campusB;
    private String suffix;

    @BeforeAll
    static void startTestDatabase() {
        var registry = new StandardServiceRegistryBuilder()
                .applySetting(AvailableSettings.JAKARTA_JDBC_URL, "jdbc:h2:mem:bookloop_trade_test;MODE=MSSQLServer")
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
            var universities = new UniversityDAO();
            campusA = new University("Campus A", "a-" + suffix + ".example");
            campusB = new University("Campus B", "b-" + suffix + ".example");
            universities.insert(session, campusA);
            universities.insert(session, campusB);
            universityIds.add(campusA.getUniversityId());
            universityIds.add(campusB.getUniversityId());
        });
    }

    @AfterEach
    void cleanFixtures() {
        database.inTransaction(session -> {
            session.createMutationQuery("delete from Message").executeUpdate();
            session.createMutationQuery("delete from Meetup").executeUpdate();
            session.createMutationQuery("delete from Exchange").executeUpdate();
            session.createMutationQuery("delete from TradeProposal").executeUpdate();
            session.createMutationQuery("delete from Book").executeUpdate();
            session.createMutationQuery("delete from Notification").executeUpdate();
            session.createMutationQuery("delete from WishlistItem").executeUpdate();
            session.createMutationQuery("delete from User").executeUpdate();
            session.createMutationQuery("delete from University").executeUpdate();
        });
        userIds.clear();
        universityIds.clear();
    }

    @Test
    void createProposalValidatesParticipantsVisibilityAndAvailability() {
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 100);
        Actor outsider = createActor("charlie", campusB, true, false, 100);

        Book requestedLobby = createBook(owner, "Discrete Math", 50, Condition.GOOD, Visibility.LOBBY);
        Book requestedPublic = createBook(owner, "Calculus", 60, Condition.GOOD, Visibility.PUBLIC);
        Book offered1 = createBook(seeker, "Python Basics", 30, Condition.GOOD, Visibility.LOBBY);
        Book offered2 = createBook(seeker, "Java Programming", 20, Condition.GOOD, Visibility.PUBLIC);

        TradeService seekerTrades = seeker.trades();

        // 1. Self trade should fail
        assertThrows(IllegalArgumentException.class, () ->
                owner.trades().createProposal(owner.id(), requestedLobby.getBookId(), List.of(offered1.getBookId())));

        // 2. Empty offers should fail
        assertThrows(IllegalArgumentException.class, () ->
                seekerTrades.createProposal(seeker.id(), requestedLobby.getBookId(), List.of()));

        // 3. Duplicate offers should fail
        assertThrows(IllegalArgumentException.class, () ->
                seekerTrades.createProposal(seeker.id(), requestedLobby.getBookId(), List.of(offered1.getBookId(), offered1.getBookId())));

        // 4. Offering someone else's book should fail
        assertThrows(SecurityException.class, () ->
                seekerTrades.createProposal(seeker.id(), requestedLobby.getBookId(), List.of(requestedPublic.getBookId())));

        // 5. Outsider proposing for LOBBY book from another university should fail
        assertThrows(SecurityException.class, () ->
                outsider.trades().createProposal(outsider.id(), requestedLobby.getBookId(), List.of(offered1.getBookId())));

        // 6. Valid multi-book proposal creation
        TradeProposal proposal = seekerTrades.createProposal(seeker.id(), requestedLobby.getBookId(),
                List.of(offered1.getBookId(), offered2.getBookId()));

        assertNotNull(proposal);
        assertEquals(ProposalStatus.PENDING, proposal.getStatus());
        assertEquals(seeker.id(), proposal.getSeeker().getUserId());
        assertEquals(owner.id(), proposal.getOriginalOwner().getUserId());
        assertEquals(requestedLobby.getBookId(), proposal.getRequestedBook().getBookId());
        assertEquals(2, proposal.getOfferedBooks().size());

        // 7. Verification of lookup methods
        TradeProposal loaded = seekerTrades.getProposalById(proposal.getProposalId());
        assertEquals(proposal.getProposalId(), loaded.getProposalId());
        assertEquals(2, seekerTrades.getOfferedBooks(proposal.getProposalId()).size());

        List<TradeProposal> ownerProposals = owner.trades().getProposalsByMember(owner.id());
        assertEquals(1, ownerProposals.size());
        assertEquals(proposal.getProposalId(), ownerProposals.get(0).getProposalId());
    }

    @Test
    void acceptProposalExecutesAtomicSettlementAndReservationsSeekerPaysOwner() {
        // Seeker offers 40 points total for a 60-point book -> settlement = +20 (seeker pays owner 20)
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 100);

        Book requested = createBook(owner, "Algorithms", 60, Condition.LIKE_NEW, Visibility.PUBLIC);
        Book offered1 = createBook(seeker, "Data Structures", 25, Condition.GOOD, Visibility.PUBLIC);
        Book offered2 = createBook(seeker, "Computer Architecture", 15, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(),
                List.of(offered1.getBookId(), offered2.getBookId()));

        // Non-owner cannot accept
        assertThrows(SecurityException.class, () -> seeker.trades().acceptProposal(proposal.getProposalId(), seeker.id()));

        // Owner accepts
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());
        assertNotNull(exchange);
        assertEquals(ExchangeStatus.ACTIVE, exchange.getStatus());
        assertEquals(20, exchange.getSettlementAmount());

        // Check balances: seeker paid 20 (100 -> 80), owner gained 20 (100 -> 120)
        assertEquals(80, getPoints(seeker.id()));
        assertEquals(120, getPoints(owner.id()));

        // Check books are reserved
        assertEquals(BookStatus.RESERVED, getBookStatus(requested.getBookId()));
        assertEquals(BookStatus.RESERVED, getBookStatus(offered1.getBookId()));
        assertEquals(BookStatus.RESERVED, getBookStatus(offered2.getBookId()));

        // Check proposal status is ACCEPTED
        assertEquals(ProposalStatus.ACCEPTED, exchange.getProposal().getStatus());
        assertEquals(ProposalStatus.ACCEPTED, seeker.trades().getProposalById(proposal.getProposalId()).getStatus());

        // Check JSON snapshot
        assertNotNull(exchange.getTradeSnapshot());
        assertTrue(exchange.getTradeSnapshot().contains("\"settlementAmount\":20"));
        assertTrue(exchange.getTradeSnapshot().contains("Algorithms"));

        // Cannot accept twice
        assertThrows(IllegalStateException.class, () -> owner.trades().acceptProposal(proposal.getProposalId(), owner.id()));
    }

    @Test
    void acceptProposalExecutesOwnerPaysSeekerWhenOfferedValueExceedsRequested() {
        // Requested book = 40, Offered books = 50 + 20 = 70 -> settlement = 40 - 70 = -30 (owner pays seeker 30)
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 100);

        Book requested = createBook(owner, "Calculus 1", 40, Condition.FAIR, Visibility.PUBLIC);
        Book offered1 = createBook(seeker, "Advanced Physics", 50, Condition.LIKE_NEW, Visibility.PUBLIC);
        Book offered2 = createBook(seeker, "Chemistry", 20, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(),
                List.of(offered1.getBookId(), offered2.getBookId()));

        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());
        assertEquals(-30, exchange.getSettlementAmount());

        // Owner paid 30 (100 -> 70), Seeker gained 30 (100 -> 130)
        assertEquals(70, getPoints(owner.id()));
        assertEquals(130, getPoints(seeker.id()));
    }

    @Test
    void acceptProposalRejectsWhenPayerHasInsufficientSpendablePoints() {
        // Seeker has 15 points, requested book = 50, offered = 20 -> difference = +30 (seeker needs 30 but has 15)
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 15);

        Book requested = createBook(owner, "Expensive Book", 50, Condition.LIKE_NEW, Visibility.PUBLIC);
        Book offered = createBook(seeker, "Cheap Book", 20, Condition.FAIR, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offered.getBookId()));

        assertThrows(IllegalStateException.class, () -> owner.trades().acceptProposal(proposal.getProposalId(), owner.id()));

        // Verification of rollback: points unchanged, books remain AVAILABLE, proposal remains PENDING
        assertEquals(15, getPoints(seeker.id()));
        assertEquals(100, getPoints(owner.id()));
        assertEquals(BookStatus.AVAILABLE, getBookStatus(requested.getBookId()));
        assertEquals(BookStatus.AVAILABLE, getBookStatus(offered.getBookId()));
        assertEquals(ProposalStatus.PENDING, proposal.getStatus());
    }

    @Test
    void incomingUnresolvedPointsAreNotSpendableUntilCompletion() {
        // Alice starts with 50 points and accepts a trade where Bob pays her 60 points.
        // Alice stored points = 110, but spendable balance must remain 50.
        Actor alice = createActor("alice", campusA, true, false, 50);
        Actor bob = createActor("bob", campusA, true, false, 100);

        Book aliceBook1 = createBook(alice, "Alice Book 1", 80, Condition.LIKE_NEW, Visibility.PUBLIC);
        Book bobBook1 = createBook(bob, "Bob Book 1", 20, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal prop1 = bob.trades().createProposal(bob.id(), aliceBook1.getBookId(), List.of(bobBook1.getBookId()));
        alice.trades().acceptProposal(prop1.getProposalId(), alice.id());

        // Stored points: Alice = 110. Spendable points: Alice = 50.
        assertEquals(110, getPoints(alice.id()));
        assertEquals(50, alice.trades().getSpendableBalance(alice.id()));

        // Now Charlie wants to trade with Alice where Alice must pay Charlie 80 points.
        // Even though Alice has 110 stored points, she only has 50 spendable points, so this must be rejected!
        Actor charlie = createActor("charlie", campusA, true, false, 100);
        Book charlieBook = createBook(charlie, "Charlie Book", 90, Condition.LIKE_NEW, Visibility.PUBLIC);
        Book aliceBook2 = createBook(alice, "Alice Book 2", 10, Condition.GOOD, Visibility.PUBLIC);

        // Settlement: Charlie's book (90) - Alice's offer (10) = 80 (Alice pays 80).
        TradeProposal prop2 = alice.trades().createProposal(alice.id(), charlieBook.getBookId(), List.of(aliceBook2.getBookId()));

        // Charlie tries to accept, but Alice's spendable points (50) < 80!
        assertThrows(IllegalStateException.class, () -> charlie.trades().acceptProposal(prop2.getProposalId(), charlie.id()));
    }

    @Test
    void acceptProposalAutomaticallyDeclinesCompetingProposals() {
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker1 = createActor("bob", campusA, true, false, 100);
        Actor seeker2 = createActor("charlie", campusA, true, false, 100);

        Book requested = createBook(owner, "Contested Book", 50, Condition.GOOD, Visibility.PUBLIC);
        Book bobOffer = createBook(seeker1, "Bob Book", 50, Condition.GOOD, Visibility.PUBLIC);
        Book charlieOffer = createBook(seeker2, "Charlie Book", 50, Condition.GOOD, Visibility.PUBLIC);

        // Both Bob and Charlie propose for Alice's Contested Book
        TradeProposal prop1 = seeker1.trades().createProposal(seeker1.id(), requested.getBookId(), List.of(bobOffer.getBookId()));
        TradeProposal prop2 = seeker2.trades().createProposal(seeker2.id(), requested.getBookId(), List.of(charlieOffer.getBookId()));

        // Alice accepts Bob's proposal
        owner.trades().acceptProposal(prop1.getProposalId(), owner.id());

        // Charlie's competing proposal must now be DECLINED
        TradeProposal refreshedProp2 = seeker2.trades().getProposalById(prop2.getProposalId());
        assertEquals(ProposalStatus.DECLINED, refreshedProp2.getStatus());
    }

    @Test
    void declineProposalMarksProposalDeclinedOnlyByOwner() {
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 100);

        Book requested = createBook(owner, "Book X", 30, Condition.FAIR, Visibility.PUBLIC);
        Book offered = createBook(seeker, "Book Y", 30, Condition.FAIR, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offered.getBookId()));

        // Seeker cannot decline
        assertThrows(SecurityException.class, () -> seeker.trades().declineProposal(proposal.getProposalId(), seeker.id()));

        // Owner declines
        owner.trades().declineProposal(proposal.getProposalId(), owner.id());
        assertEquals(ProposalStatus.DECLINED, seeker.trades().getProposalById(proposal.getProposalId()).getStatus());

        // Books remain AVAILABLE
        assertEquals(BookStatus.AVAILABLE, getBookStatus(requested.getBookId()));
        assertEquals(BookStatus.AVAILABLE, getBookStatus(offered.getBookId()));
    }

    @Test
    void meetupServiceHandlesNegotiationSupersedingAndDeadlines() {
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 100);

        Book requested = createBook(owner, "Book A", 50, Condition.GOOD, Visibility.PUBLIC);
        Book offered = createBook(seeker, "Book B", 50, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offered.getBookId()));
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());

        MeetupService meetups = seeker.meetups();

        // 1. Propose meetup in past should fail
        LocalDateTime past = LocalDateTime.now(ZoneOffset.UTC).minusHours(1);
        assertThrows(IllegalArgumentException.class, () ->
                meetups.proposeMeetup(exchange.getExchangeId(), seeker.id(), "Library 1st Floor", past));

        // 2. Propose meetup in future
        LocalDateTime future1 = LocalDateTime.now(ZoneOffset.UTC).plusDays(2);
        Meetup m1 = meetups.proposeMeetup(exchange.getExchangeId(), seeker.id(), "Library 1st Floor", future1);
        assertNotNull(m1);
        assertEquals(MeetupStatus.PENDING, m1.getStatus());

        // 3. Proposer cannot accept their own meetup
        assertThrows(SecurityException.class, () ->
                meetups.respondToMeetup(m1.getMeetupId(), seeker.id(), MeetupStatus.ACCEPTED));

        // 4. Other participant accepts meetup
        Meetup accepted1 = owner.meetups().respondToMeetup(m1.getMeetupId(), owner.id(), MeetupStatus.ACCEPTED);
        assertEquals(MeetupStatus.ACCEPTED, accepted1.getStatus());

        Optional<Meetup> currentAccepted = meetups.getAcceptedMeetup(exchange.getExchangeId());
        assertTrue(currentAccepted.isPresent());
        assertEquals(m1.getMeetupId(), currentAccepted.get().getMeetupId());

        Optional<LocalDateTime> deadline = meetups.getMeetupDeadline(exchange.getExchangeId());
        assertTrue(deadline.isPresent());
        assertEquals(future1.plusHours(24), deadline.get());

        // 5. Counter-proposal / rescheduling replaces accepted meetup with superseded
        LocalDateTime future2 = LocalDateTime.now(ZoneOffset.UTC).plusDays(3);
        Meetup m2 = owner.meetups().proposeMeetup(exchange.getExchangeId(), owner.id(), "Student Center", future2);
        assertEquals(MeetupStatus.PENDING, m2.getStatus());

        // Seeker accepts the new arrangement
        Meetup accepted2 = seeker.meetups().respondToMeetup(m2.getMeetupId(), seeker.id(), MeetupStatus.ACCEPTED);
        assertEquals(MeetupStatus.ACCEPTED, accepted2.getStatus());

        // Old accepted meetup is now SUPERSEDED
        database.inTransaction(session -> {
            Meetup oldM1 = session.find(Meetup.class, m1.getMeetupId());
            assertEquals(MeetupStatus.SUPERSEDED, oldM1.getStatus());
        });

        assertEquals(m2.getMeetupId(), meetups.getAcceptedMeetup(exchange.getExchangeId()).orElseThrow().getMeetupId());
    }

    @Test
    void messageServiceEnforcesParticipantsAndSupportsIncrementalPolling() {
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 100);
        Actor outsider = createActor("charlie", campusB, true, false, 100);

        Book requested = createBook(owner, "Networking", 40, Condition.GOOD, Visibility.PUBLIC);
        Book offered = createBook(seeker, "Security", 40, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offered.getBookId()));

        // Outsider cannot send or read messages
        assertThrows(SecurityException.class, () ->
                outsider.messages().sendMessage(proposal.getProposalId(), outsider.id(), "Hello"));
        assertThrows(SecurityException.class, () ->
                outsider.messages().getMessages(proposal.getProposalId(), outsider.id(), 0));

        // Blank message fails
        assertThrows(IllegalArgumentException.class, () ->
                seeker.messages().sendMessage(proposal.getProposalId(), seeker.id(), "   "));

        // Seeker sends message 1
        Message msg1 = seeker.messages().sendMessage(proposal.getProposalId(), seeker.id(), "Hi Alice, let's trade!");
        assertNotNull(msg1);
        assertEquals("Hi Alice, let's trade!", msg1.getContent());

        // Owner sends message 2
        Message msg2 = owner.messages().sendMessage(proposal.getProposalId(), owner.id(), "Sure Bob, looks good.");
        assertNotNull(msg2);

        // Full poll from beginning
        List<Message> allMessages = seeker.messages().getMessages(proposal.getProposalId(), seeker.id(), 0);
        assertEquals(2, allMessages.size());

        // Incremental poll after message 1 returns only message 2
        List<Message> newMessages = seeker.messages().getMessages(proposal.getProposalId(), seeker.id(), msg1.getMessageId());
        assertEquals(1, newMessages.size());
        assertEquals(msg2.getMessageId(), newMessages.get(0).getMessageId());
    }

    @Test
    void privateReadsRequireParticipantAndCounterProposeValidates() {
        Actor owner = createActor("alice", campusA, true, false, 100);
        Actor seeker = createActor("bob", campusA, true, false, 100);
        Actor outsider = createActor("charlie", campusB, true, false, 100);

        Book requested = createBook(owner, "Book A", 50, Condition.GOOD, Visibility.PUBLIC);
        Book offered = createBook(seeker, "Book B", 50, Condition.GOOD, Visibility.PUBLIC);
        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offered.getBookId()));
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());
        int pid = proposal.getProposalId();
        int eid = exchange.getExchangeId();

        LocalDateTime t1 = LocalDateTime.now(ZoneOffset.UTC).plusDays(2);
        Meetup m1 = seeker.meetups().proposeMeetup(eid, seeker.id(), "Library", t1);

        assertThrows(SecurityException.class, () -> outsider.trades().getProposalById(pid));
        assertThrows(SecurityException.class, () -> outsider.trades().getOfferedBooks(pid));
        assertThrows(SecurityException.class, () -> outsider.trades().getSpendableBalance(owner.id()));
        assertThrows(SecurityException.class, () -> outsider.exchanges().getExchangeById(eid));
        assertThrows(SecurityException.class, () -> outsider.exchanges().getExchangeByProposal(pid));
        assertThrows(SecurityException.class, () -> outsider.meetups().getAcceptedMeetup(eid));
        assertThrows(SecurityException.class, () -> outsider.meetups().getMeetupsByExchange(eid));
        assertThrows(SecurityException.class, () -> outsider.meetups().getMeetupDeadline(eid));
        assertEquals(1, owner.meetups().getMeetupsByExchange(eid).size());

        // Counter validation: outsider and proposer rejected, past time rejected, valid counter supersedes
        assertThrows(SecurityException.class, () -> outsider.meetups().counterPropose(m1.getMeetupId(), outsider.id(), "Cafe", t1));
        assertThrows(SecurityException.class, () -> seeker.meetups().counterPropose(m1.getMeetupId(), seeker.id(), "Cafe", t1));
        assertThrows(IllegalArgumentException.class, () ->
                owner.meetups().counterPropose(m1.getMeetupId(), owner.id(), "Cafe", LocalDateTime.now(ZoneOffset.UTC).minusDays(1)));
        Meetup m2 = owner.meetups().counterPropose(m1.getMeetupId(), owner.id(), "Cafe", t1.plusDays(1));
        assertEquals(MeetupStatus.PENDING, m2.getStatus());
        assertEquals(MeetupStatus.SUPERSEDED, seeker.meetups().getMeetupsByExchange(eid).stream()
                .filter(m -> m.getMeetupId() == m1.getMeetupId()).findFirst().orElseThrow().getStatus());
    }

    // Helper utilities
    private Actor createActor(String name, University university, boolean verified, boolean suspended, int points) {
        Member member = database.fromTransaction(session -> {
            Member stored = new Member(name, name + "@" + university.getEmailDomain(), HASH,
                    session.getReference(University.class, university.getUniversityId()));
            stored.setCity("Lahore");
            stored.setArea("Model Town");
            stored.setVerified(verified);
            stored.setSuspended(suspended);
            stored.setPoints(points);
            stored.setTrustRating(BigDecimal.valueOf(3.00));
            new UserDAO().insert(session, stored);
            return stored;
        });
        userIds.add(member.getUserId());

        AuthService auth = new AuthService(database, (address, code) -> {
            throw new AssertionError("Test fixtures should not send email");
        }, Clock.systemUTC());

        if (verified && !suspended) {
            auth.login(member.getEmail(), PASSWORD);
        }

        Clock clock = Clock.systemUTC();
        return new Actor(member.getUserId(), auth,
                new TradeService(database, auth, clock),
                new ExchangeService(database, auth, clock),
                new MeetupService(database, auth, clock),
                new MessageService(database, auth, clock));
    }

    private Book createBook(Actor owner, String title, int points, Condition condition, Visibility visibility) {
        return database.fromTransaction(session -> {
            Member member = session.find(Member.class, owner.id());
            Book book = new Book(member, title, "Author", "Computing", condition, points, visibility);
            new BookDAO().insert(session, book);
            return book;
        });
    }

    private int getPoints(int userId) {
        return database.fromTransaction(session -> session.find(Member.class, userId).getPoints());
    }

    private BookStatus getBookStatus(int bookId) {
        return database.fromTransaction(session -> session.find(Book.class, bookId).getStatus());
    }

    private record Actor(int id, AuthService auth, TradeService trades, ExchangeService exchanges,
                         MeetupService meetups, MessageService messages) {
    }
}
