package com.bookloop.dao;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.bookloop.model.Administrator;
import com.bookloop.model.Book;
import com.bookloop.model.Condition;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.FlagStatus;
import com.bookloop.model.ListingFlag;
import com.bookloop.model.Meetup;
import com.bookloop.model.MeetupStatus;
import com.bookloop.model.Member;
import com.bookloop.model.Message;
import com.bookloop.model.Notification;
import com.bookloop.model.ProposalStatus;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.University;
import com.bookloop.model.Visibility;
import com.bookloop.model.WishlistItem;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlServerPersistenceIT {
    private static final LocalDateTime TIME = LocalDateTime.of(2026, 11, 24, 13, 0, 0, 123_456_700);
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));
    private static SessionFactory factory;

    @BeforeAll
    static void connectAndValidateSchema() throws Exception {
        factory = SqlServerTestDatabase.open();
    }

    @AfterAll
    static void closeFactory() {
        if (factory != null) {
            factory.close();
        }
    }

    @Test
    void persistsAndReloadsSharedGraphWithParameterizedDaos() {
        inRollbackTransaction(session -> {
            String suffix = suffix();
            University campus = insertUniversity(session, "campus-" + suffix + ".example");
            University otherCampus = insertUniversity(session, "other-" + suffix + ".example");
            UserDAO users = new UserDAO();
            Member owner = new Member("Original owner", "owner@" + campus.getEmailDomain(), HASH, campus);
            owner.setCity("Lahore");
            owner.setArea("Model Town");
            Member seeker = new Member("Book seeker", "seeker@" + campus.getEmailDomain(), HASH, campus);
            users.insert(session, owner);
            users.insert(session, seeker);

            BookDAO books = new BookDAO();
            Book requested = new Book(owner, "Café 100% [Lab] " + suffix, "O'Neil", "Computing",
                    Condition.GOOD, 60, Visibility.LOBBY);
            Book offered = new Book(seeker, "Operating Systems", "R. Author", "Computing",
                    Condition.FAIR, 85, Visibility.PUBLIC);
            books.insert(session, requested);
            books.insert(session, offered);

            WishlistItem wishlist = new WishlistItem(seeker, requested.getTitle(), "Computing");
            Notification notification = new Notification(seeker, "A matching book is available", TIME);
            WishlistDAO wishlists = new WishlistDAO();
            NotificationDAO notifications = new NotificationDAO();
            wishlists.insert(session, wishlist);
            notifications.insert(session, notification);

            TradeProposal proposal = new TradeProposal(seeker, requested, List.of(offered), TIME);
            proposal.setStatus(ProposalStatus.ACCEPTED);
            ProposalDAO proposals = new ProposalDAO();
            proposals.insert(session, proposal);

            Exchange exchange = new Exchange(proposal, -25, "{\"settlementAmount\":-25}");
            ExchangeDAO exchanges = new ExchangeDAO();
            exchanges.insert(session, exchange);
            Meetup meetup = new Meetup(exchange, owner, "Campus café", TIME.plusDays(1));
            meetup.setStatus(MeetupStatus.ACCEPTED);
            MeetupDAO meetups = new MeetupDAO();
            meetups.insert(session, meetup);

            MessageDAO messages = new MessageDAO();
            Message message = new Message(proposal, seeker, "Thanks — see you there!", TIME);
            messages.insert(session, message);
            ListingFlagDAO flags = new ListingFlagDAO();
            ListingFlag flag = new ListingFlag(requested, seeker, "Condition needs review");
            flags.insert(session, flag);
            session.flush();
            session.clear();

            assertEquals(campus.getUniversityId(), new UniversityDAO().findByDomain(session, campus.getEmailDomain())
                    .orElseThrow().getUniversityId());
            Member reloadedOwner = assertInstanceOf(Member.class, users.findByEmail(session, owner.getEmail()).orElseThrow());
            assertEquals(campus.getUniversityId(), reloadedOwner.getUniversity().getUniversityId());
            assertTrue(users.findByEmail(session, "' OR 1=1 --").isEmpty());

            Book locked = books.getByIdForUpdate(session, requested.getBookId());
            assertEquals(requested.getTitle(), locked.getTitle());
            assertEquals(List.of(requested.getBookId()), books.search(session, Visibility.LOBBY, campus.getUniversityId(),
                    "100% [Lab]", "Lahore", "Model Town", Condition.GOOD, "Computing", 50, 70)
                    .stream().map(Book::getBookId).toList());
            assertTrue(books.search(session, Visibility.LOBBY, otherCampus.getUniversityId(), suffix,
                    null, null, null, null, null, null).isEmpty());
            assertTrue(books.search(session, Visibility.PUBLIC, null, suffix,
                    null, null, null, null, null, null).isEmpty());
            assertEquals(1, books.findAvailableByOwner(session, owner.getUserId()).size());

            assertEquals(wishlist.getItemId(), wishlists.findByUser(session, seeker.getUserId()).get(0).getItemId());
            assertTrue(wishlists.findByTitle(session, " " + requested.getTitle().toUpperCase(java.util.Locale.ROOT) + " ")
                    .stream().anyMatch(item -> item.getItemId() == wishlist.getItemId()));
            assertEquals(TIME, notifications.findByUser(session, seeker.getUserId()).get(0).getCreatedAt());

            locked.setOwner(assertInstanceOf(Member.class, users.getById(session, seeker.getUserId())));
            session.flush();
            session.clear();

            TradeProposal historical = proposals.getByIdForUpdate(session, proposal.getProposalId());
            assertEquals(owner.getUserId(), historical.getOriginalOwner().getUserId());
            assertEquals(seeker.getUserId(), historical.getRequestedBook().getOwner().getUserId());
            assertEquals(offered.getBookId(), proposals.findOfferedBooks(session, proposal.getProposalId()).get(0).getBookId());
            assertEquals(1, proposals.findByMember(session, owner.getUserId()).size());

            Exchange savedExchange = exchanges.findByProposal(session, proposal.getProposalId()).orElseThrow();
            assertEquals(-25, savedExchange.getSettlementAmount());
            assertEquals(exchange.getTradeSnapshot(), savedExchange.getTradeSnapshot());
            assertEquals(1, exchanges.findByMember(session, seeker.getUserId()).size());
            assertTrue(exchanges.findByStatus(session, ExchangeStatus.ACTIVE).stream()
                    .anyMatch(found -> found.getExchangeId() == exchange.getExchangeId()));
            Meetup agreed = meetups.findAccepted(session, exchange.getExchangeId()).orElseThrow();
            assertEquals(owner.getUserId(), agreed.getProposer().getUserId());
            assertEquals(TIME.plusDays(1), agreed.getMeetTime());
            assertEquals(meetup.getMeetupId(), meetups.findByExchange(session, exchange.getExchangeId()).get(0).getMeetupId());
            List<Message> transcript = messages.findByProposalAfter(session, proposal.getProposalId(), 0);
            assertEquals(message.getContent(), transcript.get(0).getContent());
            assertTrue(messages.findByProposalAfter(session, proposal.getProposalId(), message.getMessageId()).isEmpty());
            assertTrue(flags.findByStatus(session, FlagStatus.PENDING).stream()
                    .anyMatch(found -> found.getFlagId() == flag.getFlagId()));
        });
    }

    @Test
    void commitsOwnRowAndRollsBackSeparateTransaction() {
        UniversityDAO universities = new UniversityDAO();
        String committed = "commit-" + suffix() + ".example";
        String rolledBack = "rollback-" + suffix() + ".example";
        int id = factory.fromTransaction(session -> insertUniversity(session, committed).getUniversityId());
        try {
            inRollbackTransaction(session -> {
                assertEquals(id, universities.findByDomain(session, committed).orElseThrow().getUniversityId());
                insertUniversity(session, rolledBack);
                session.flush();
            });
            factory.inTransaction(session -> assertFalse(universities.findByDomain(session, rolledBack).isPresent()));
        } finally {
            factory.inTransaction(session -> universities.remove(session, id));
        }
    }

    @Test
    void databaseRejectsDuplicateKeysAndInvalidForeignKeys() {
        String domain = "unique-" + suffix() + ".example";
        assertThrows(ConstraintViolationException.class, () -> inRollbackTransaction(session -> {
            insertUniversity(session, domain);
            insertUniversity(session, domain);
            session.flush();
        }));
        assertThrows(ConstraintViolationException.class, () -> inRollbackTransaction(session ->
                session.createNativeMutationQuery("insert into dbo.WISHLIST_ITEM (user_id, title) values (:userId, :title)")
                        .setParameter("userId", -1)
                        .setParameter("title", "Orphaned item")
                        .executeUpdate()));
    }

    @Test
    void seedIsRepeatableAndStoresOnlyBcryptHash() {
        inRollbackTransaction(session -> {
            String domain = "seed-" + suffix() + ".example";
            String adminEmail = "admin@" + domain;
            DatabaseSeeder.seed(session, "Seed campus", domain, "Seed administrator", adminEmail, () -> PASSWORD);
            DatabaseSeeder.seed(session, "Another name", domain, "Another name", adminEmail, () -> {
                throw new AssertionError("An existing administrator does not need a new password");
            });
            session.flush();
            session.clear();

            assertEquals("Seed campus", new UniversityDAO().findByDomain(session, domain).orElseThrow().getName());
            Administrator admin = assertInstanceOf(Administrator.class,
                    new UserDAO().findByEmail(session, adminEmail).orElseThrow());
            assertTrue(admin.isVerified());
            assertTrue(BCrypt.checkpw(PASSWORD, admin.getPasswordHash()));
            assertFalse(admin.getPasswordHash().equals(PASSWORD));
        });
    }

    private static University insertUniversity(Session session, String domain) {
        University university = new University("Test university", domain);
        new UniversityDAO().insert(session, university);
        return university;
    }

    private static void inRollbackTransaction(Consumer<Session> work) {
        try (Session session = factory.openSession()) {
            Transaction transaction = session.beginTransaction();
            try {
                work.accept(session);
            } finally {
                if (transaction.isActive()) {
                    transaction.rollback();
                }
            }
        }
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
