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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
