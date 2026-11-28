package com.bookloop.dao;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.*;

class SqlServerTradingIT {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));
    private static SessionFactory factory;

    private final List<Integer> userIds = new ArrayList<>();
    private final List<Integer> universityIds = new ArrayList<>();
    private University campusA;
    private University campusB;
    private String suffix;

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
            var universities = new UniversityDAO();
            campusA = new University("SQL Campus A " + suffix, "sqla-" + suffix + ".example");
            campusB = new University("SQL Campus B " + suffix, "sqlb-" + suffix + ".example");
            universities.insert(session, campusA);
            universities.insert(session, campusB);
            universityIds.add(campusA.getUniversityId());
            universityIds.add(campusB.getUniversityId());
        });
    }

    @AfterEach
    void cleanFixtures() {
        factory.inTransaction(session -> {
            if (!userIds.isEmpty()) {
                session.createMutationQuery("delete from Message m where m.sender.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Meetup m where m.proposer.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Exchange e where e.proposal.seeker.userId in :ids or e.proposal.originalOwner.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from TradeProposal p where p.seeker.userId in :ids or p.originalOwner.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Book b where b.owner.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Notification n where n.user.userId in :ids").setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from WishlistItem w where w.user.userId in :ids").setParameterList("ids", userIds).executeUpdate();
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
    void sqlServerEnforcesAtomicAcceptanceAndTableConstraints() {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 100);

        Book requested = createBook(owner, "SQL Server Internals", 75, Condition.LIKE_NEW, Visibility.PUBLIC);
        Book offer1 = createBook(seeker, "Database Systems", 40, Condition.GOOD, Visibility.PUBLIC);
        Book offer2 = createBook(seeker, "Data Warehousing", 25, Condition.GOOD, Visibility.PUBLIC);

        // Multi-book proposal on SQL Server
        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(),
                List.of(offer1.getBookId(), offer2.getBookId()));
        assertNotNull(proposal);

        // Accept on SQL Server
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());
        assertNotNull(exchange);
        assertEquals(10, exchange.getSettlementAmount()); // 75 - 65 = 10 (seeker pays owner 10)

        // Points updated on SQL Server
        assertEquals(90, getPoints(seeker.id()));
        assertEquals(110, getPoints(owner.id()));

        // Books reserved
        assertEquals(BookStatus.RESERVED, getBookStatus(requested.getBookId()));
        assertEquals(BookStatus.RESERVED, getBookStatus(offer1.getBookId()));
        assertEquals(BookStatus.RESERVED, getBookStatus(offer2.getBookId()));
    }

    @Test
    void sqlServerEnforcesFilteredUniqueIndexOnAcceptedMeetups() {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 100);

        Book requested = createBook(owner, "Book 1", 50, Condition.GOOD, Visibility.PUBLIC);
        Book offer = createBook(seeker, "Book 2", 50, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offer.getBookId()));
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());

        // Propose meetup 1
        LocalDateTime time1 = LocalDateTime.now(ZoneOffset.UTC).plusDays(2);
        Meetup m1 = seeker.meetups().proposeMeetup(exchange.getExchangeId(), seeker.id(), "Central Cafe", time1);

        // Owner accepts meetup 1
        Meetup accepted1 = owner.meetups().respondToMeetup(m1.getMeetupId(), owner.id(), MeetupStatus.ACCEPTED);
        assertEquals(MeetupStatus.ACCEPTED, accepted1.getStatus());

        // Propose meetup 2 to reschedule
        LocalDateTime time2 = LocalDateTime.now(ZoneOffset.UTC).plusDays(4);
        Meetup m2 = owner.meetups().proposeMeetup(exchange.getExchangeId(), owner.id(), "Campus Library", time2);

        // Seeker accepts meetup 2 -> meetup 1 MUST become SUPERSEDED cleanly without violating UQ_MEETUP_accepted
        Meetup accepted2 = seeker.meetups().respondToMeetup(m2.getMeetupId(), seeker.id(), MeetupStatus.ACCEPTED);
        assertEquals(MeetupStatus.ACCEPTED, accepted2.getStatus());

        Optional<Meetup> current = seeker.meetups().getAcceptedMeetup(exchange.getExchangeId());
        assertTrue(current.isPresent());
        assertEquals(m2.getMeetupId(), current.get().getMeetupId());
    }

    @Test
    void sqlServerMessagingMeetsSub5SecondDeliveryTarget() {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 100);

        Book requested = createBook(owner, "Algorithms SQL", 50, Condition.GOOD, Visibility.PUBLIC);
        Book offer = createBook(seeker, "Networks SQL", 50, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offer.getBookId()));

        long start = System.nanoTime();
        Message sent = seeker.messages().sendMessage(proposal.getProposalId(), seeker.id(), "Testing latency");
        List<Message> received = owner.messages().getMessages(proposal.getProposalId(), owner.id(), 0);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(1, received.size());
        assertEquals(sent.getMessageId(), received.get(0).getMessageId());
        assertTrue(elapsedMs < 5000, "Message round trip latency should be well under 5 seconds (NFR-02), was: " + elapsedMs + " ms");
    }

    @Test
    @Timeout(60)
    void counterProposeFlowCompletesWithoutLockWait() {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 100);
        Book requested = createBook(owner, "Counter Book 1", 50, Condition.GOOD, Visibility.PUBLIC);
        Book offer = createBook(seeker, "Counter Book 2", 50, Condition.GOOD, Visibility.PUBLIC);
        Exchange exchange = owner.trades().acceptProposal(seeker.trades()
                .createProposal(seeker.id(), requested.getBookId(), List.of(offer.getBookId())).getProposalId(), owner.id());
        int eid = exchange.getExchangeId();

        Meetup m1 = seeker.meetups().proposeMeetup(eid, seeker.id(), "Library", LocalDateTime.now(ZoneOffset.UTC).plusDays(2));
        Meetup m2 = owner.meetups().counterPropose(m1.getMeetupId(), owner.id(), "Cafe", LocalDateTime.now(ZoneOffset.UTC).plusDays(3));
        assertEquals(MeetupStatus.PENDING, m2.getStatus());
        Meetup accepted = seeker.meetups().respondToMeetup(m2.getMeetupId(), seeker.id(), MeetupStatus.ACCEPTED);
        assertEquals(MeetupStatus.ACCEPTED, accepted.getStatus());

        List<Meetup> history = owner.meetups().getMeetupsByExchange(eid);
        assertEquals(2, history.size());
        assertEquals(MeetupStatus.SUPERSEDED, history.stream().filter(m -> m.getMeetupId() == m1.getMeetupId()).findFirst().orElseThrow().getStatus());
        assertEquals(m2.getMeetupId(), owner.meetups().getAcceptedMeetup(eid).orElseThrow().getMeetupId());
    }

    @Test
    void equalValueTradeTransfersNoPoints() {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 100);
        Book requested = createBook(owner, "Equal 1", 60, Condition.GOOD, Visibility.PUBLIC);
        Book offer1 = createBook(seeker, "Equal 2", 35, Condition.GOOD, Visibility.PUBLIC);
        Book offer2 = createBook(seeker, "Equal 3", 25, Condition.GOOD, Visibility.PUBLIC);

        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(),
                List.of(offer1.getBookId(), offer2.getBookId()));
        Exchange exchange = owner.trades().acceptProposal(proposal.getProposalId(), owner.id());

        assertEquals(0, exchange.getSettlementAmount());
        assertEquals(ExchangeStatus.ACTIVE, exchange.getStatus());
        assertEquals(100, getPoints(seeker.id()));
        assertEquals(100, getPoints(owner.id()));
        assertEquals(BookStatus.RESERVED, getBookStatus(requested.getBookId()));
    }

    @Test
    void multiBookTradesInBothDirectionsPersistSignedSettlementAndSnapshot() throws Exception {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 100);

        // Seeker pays: requested 90 vs offered 30 + 20 -> +40
        Book req1 = createBook(owner, "Pay Requested", 90, Condition.GOOD, Visibility.PUBLIC);
        Book o1 = createBook(seeker, "Pay Offer A", 30, Condition.GOOD, Visibility.PUBLIC);
        Book o2 = createBook(seeker, "Pay Offer B", 20, Condition.GOOD, Visibility.PUBLIC);
        Exchange pay = owner.trades().acceptProposal(seeker.trades()
                .createProposal(seeker.id(), req1.getBookId(), List.of(o1.getBookId(), o2.getBookId())).getProposalId(), owner.id());
        assertEquals(40, pay.getSettlementAmount());
        assertEquals(60, getPoints(seeker.id()));
        assertEquals(140, getPoints(owner.id()));
        assertSnapshot(pay.getExchangeId(), 40, seeker.id(), owner.id(), req1, List.of(o1, o2));

        // Owner pays: requested 20 vs offered 40 + 25 -> -45
        Book req2 = createBook(owner, "Refund Requested", 20, Condition.GOOD, Visibility.PUBLIC);
        Book o3 = createBook(seeker, "Refund Offer A", 40, Condition.GOOD, Visibility.PUBLIC);
        Book o4 = createBook(seeker, "Refund Offer B", 25, Condition.GOOD, Visibility.PUBLIC);
        Exchange refund = owner.trades().acceptProposal(seeker.trades()
                .createProposal(seeker.id(), req2.getBookId(), List.of(o3.getBookId(), o4.getBookId())).getProposalId(), owner.id());
        assertEquals(-45, refund.getSettlementAmount());
        assertEquals(105, getPoints(seeker.id()));
        assertEquals(95, getPoints(owner.id()));
        assertSnapshot(refund.getExchangeId(), -45, seeker.id(), owner.id(), req2, List.of(o3, o4));

        factory.inTransaction(session -> {
            Exchange stored = session.find(Exchange.class, refund.getExchangeId());
            assertEquals(-45, stored.getSettlementAmount());
            assertEquals(seeker.id(), stored.getProposal().getSeeker().getUserId());
            assertEquals(owner.id(), stored.getProposal().getOriginalOwner().getUserId());
        });
    }

    private void assertSnapshot(int exchangeId, int settlement, int seekerId, int ownerId, Book requested, List<Book> offered) throws Exception {
        String raw = factory.fromTransaction(session -> session.find(Exchange.class, exchangeId).getTradeSnapshot());
        JsonNode root = new ObjectMapper().readTree(raw);
        assertEquals(settlement, root.get("settlementAmount").asInt());
        assertEquals(seekerId, root.get("seeker").get("userId").asInt());
        assertEquals(ownerId, root.get("originalOwner").get("userId").asInt());
        assertEquals(requested.getBookId(), root.get("requestedBook").get("bookId").asInt());
        assertEquals(requested.getTitle(), root.get("requestedBook").get("title").asText());
        assertEquals(requested.getPointValue(), root.get("requestedBook").get("pointValue").asInt());
        assertEquals(offered.size(), root.get("offeredBooks").size());
        for (Book expected : offered) {
            JsonNode node = null;
            for (JsonNode candidate : root.get("offeredBooks")) {
                if (candidate.get("bookId").asInt() == expected.getBookId()) {
                    node = candidate;
                }
            }
            assertNotNull(node, "snapshot is missing offered book " + expected.getTitle());
            assertEquals(expected.getTitle(), node.get("title").asText());
            assertEquals(expected.getPointValue(), node.get("pointValue").asInt());
        }
        assertNotNull(LocalDateTime.parse(root.get("acceptedAtUtc").asText()));
    }

    @Test
    void insufficientSpendableBalanceLeavesNoPartialWrites() {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 30);
        Book requested = createBook(owner, "Costly", 90, Condition.GOOD, Visibility.PUBLIC);
        Book offer = createBook(seeker, "Cheap", 10, Condition.GOOD, Visibility.PUBLIC);
        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offer.getBookId()));

        assertThrows(IllegalStateException.class, () -> owner.trades().acceptProposal(proposal.getProposalId(), owner.id()));

        assertEquals(30, getPoints(seeker.id()));
        assertEquals(100, getPoints(owner.id()));
        assertEquals(BookStatus.AVAILABLE, getBookStatus(requested.getBookId()));
        assertEquals(BookStatus.AVAILABLE, getBookStatus(offer.getBookId()));
        factory.inTransaction(session -> {
            assertEquals(ProposalStatus.PENDING, session.find(TradeProposal.class, proposal.getProposalId()).getStatus());
            assertTrue(new ExchangeDAO().findByProposal(session, proposal.getProposalId()).isEmpty());
        });
    }

    @Test
    @Timeout(120)
    void concurrentAcceptanceOfCompetingProposalsCreatesExactlyOneExchange() throws Exception {
        for (int round = 0; round < 3; round++) {
            Actor owner = actor("owner" + round, campusA, true, false, 100);
            Actor bob = actor("bob" + round, campusA, true, false, 100);
            Actor carol = actor("carol" + round, campusA, true, false, 100);
            Book requested = createBook(owner, "Contested " + round, 50, Condition.GOOD, Visibility.PUBLIC);
            Book bobOffer = createBook(bob, "Bob Offer " + round, 40, Condition.GOOD, Visibility.PUBLIC);
            Book carolOffer = createBook(carol, "Carol Offer " + round, 40, Condition.GOOD, Visibility.PUBLIC);
            TradeProposal p1 = bob.trades().createProposal(bob.id(), requested.getBookId(), List.of(bobOffer.getBookId()));
            TradeProposal p2 = carol.trades().createProposal(carol.id(), requested.getBookId(), List.of(carolOffer.getBookId()));

            // One AuthService holds one signed-in user: each thread gets its own signed-in owner stack
            Actor ownerTwo = signIn(owner.id());
            var pool = Executors.newFixedThreadPool(2);
            var gate = new CountDownLatch(1);
            List<Future<Exchange>> results = new ArrayList<>();
            results.add(pool.submit(() -> {
                gate.await();
                return owner.trades().acceptProposal(p1.getProposalId(), owner.id());
            }));
            results.add(pool.submit(() -> {
                gate.await();
                return ownerTwo.trades().acceptProposal(p2.getProposalId(), ownerTwo.id());
            }));
            gate.countDown();
            int succeeded = 0;
            for (Future<Exchange> result : results) {
                try {
                    result.get(60, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException expected) {
                    if (!(expected.getCause() instanceof IllegalStateException)) {
                        throw new AssertionError("competing acceptance must fail with IllegalStateException", expected.getCause());
                    }
                }
            }
            pool.shutdownNow();

            assertEquals(1, succeeded, "exactly one competing acceptance may win");
            factory.inTransaction(session -> {
                long exchanges = session.createSelectionQuery(
                        "select count(e) from Exchange e where e.proposal.proposalId in (:ids)", Long.class)
                        .setParameter("ids", List.of(p1.getProposalId(), p2.getProposalId())).getSingleResult();
                assertEquals(1L, exchanges);
                ProposalStatus s1 = session.find(TradeProposal.class, p1.getProposalId()).getStatus();
                ProposalStatus s2 = session.find(TradeProposal.class, p2.getProposalId()).getStatus();
                boolean bobWon = s1 == ProposalStatus.ACCEPTED;
                assertEquals(ProposalStatus.ACCEPTED, bobWon ? s1 : s2);
                assertEquals(ProposalStatus.DECLINED, bobWon ? s2 : s1);
                assertEquals(BookStatus.RESERVED, session.find(Book.class, requested.getBookId()).getStatus());
                assertEquals(bobWon ? BookStatus.RESERVED : BookStatus.AVAILABLE, session.find(Book.class, bobOffer.getBookId()).getStatus());
                assertEquals(bobWon ? BookStatus.AVAILABLE : BookStatus.RESERVED, session.find(Book.class, carolOffer.getBookId()).getStatus());
                // Points moved exactly once: the winning seeker pays the owner 10
                assertEquals(110, session.find(Member.class, owner.id()).getPoints());
                assertEquals(bobWon ? 90 : 100, session.find(Member.class, bob.id()).getPoints());
                assertEquals(bobWon ? 100 : 90, session.find(Member.class, carol.id()).getPoints());
            });
        }
    }

    @Test
    void inboxPollReturnsOtherParticipantsMessageWithinFiveSeconds() {
        Actor owner = actor("alice", campusA, true, false, 100);
        Actor seeker = actor("bob", campusA, true, false, 100);
        Book requested = createBook(owner, "Inbox 1", 50, Condition.GOOD, Visibility.PUBLIC);
        Book offer = createBook(seeker, "Inbox 2", 50, Condition.GOOD, Visibility.PUBLIC);
        TradeProposal proposal = seeker.trades().createProposal(seeker.id(), requested.getBookId(), List.of(offer.getBookId()));

        Message first = seeker.messages().sendMessage(proposal.getProposalId(), seeker.id(), "first");

        long start = System.nanoTime();
        Message second = owner.messages().sendMessage(proposal.getProposalId(), owner.id(), "reply");
        List<Message> polled = seeker.messages().getMessages(proposal.getProposalId(), seeker.id(), first.getMessageId());
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(1, polled.size());
        assertEquals(second.getMessageId(), polled.get(0).getMessageId());
        assertEquals("reply", polled.get(0).getContent());
        assertTrue(elapsedMs < 5000, "send + poll took " + elapsedMs + " ms (NFR-02 requires < 5000)");
    }

    /** A second service stack signed in as an existing member, with its own AuthService. */
    private Actor signIn(int memberId) {
        String email = factory.fromTransaction(session -> session.find(Member.class, memberId).getEmail());
        AuthService auth = new AuthService(factory, (address, code) -> {
            throw new AssertionError("Test fixtures should not send email");
        }, Clock.systemUTC());
        auth.login(email, PASSWORD);
        Clock clock = Clock.systemUTC();
        return new Actor(memberId, auth,
                new TradeService(factory, auth, clock),
                new ExchangeService(factory, auth, clock),
                new MeetupService(factory, auth, clock),
                new MessageService(factory, auth, clock));
    }

    private Actor actor(String name, University university, boolean verified, boolean suspended, int points) {
        Member member = factory.fromTransaction(session -> {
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

        AuthService auth = new AuthService(factory, (address, code) -> {
            throw new AssertionError("Test fixtures should not send email");
        }, Clock.systemUTC());

        if (verified && !suspended) {
            auth.login(member.getEmail(), PASSWORD);
        }

        Clock clock = Clock.systemUTC();
        return new Actor(member.getUserId(), auth,
                new TradeService(factory, auth, clock),
                new ExchangeService(factory, auth, clock),
                new MeetupService(factory, auth, clock),
                new MessageService(factory, auth, clock));
    }

    private Book createBook(Actor owner, String title, int points, Condition condition, Visibility visibility) {
        return factory.fromTransaction(session -> {
            Member member = session.find(Member.class, owner.id());
            Book book = new Book(member, title, "Author", "Computing", condition, points, visibility);
            new BookDAO().insert(session, book);
            return book;
        });
    }

    private int getPoints(int userId) {
        return factory.fromTransaction(session -> session.find(Member.class, userId).getPoints());
    }

    private BookStatus getBookStatus(int bookId) {
        return factory.fromTransaction(session -> session.find(Book.class, bookId).getStatus());
    }

    private record Actor(int id, AuthService auth, TradeService trades, ExchangeService exchanges,
                         MeetupService meetups, MessageService messages) {
    }
}
