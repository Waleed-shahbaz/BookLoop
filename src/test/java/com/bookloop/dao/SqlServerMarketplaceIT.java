package com.bookloop.dao;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToIntFunction;

import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Member;
import com.bookloop.model.Notification;
import com.bookloop.model.University;
import com.bookloop.model.Visibility;
import com.bookloop.model.WishlistItem;
import com.bookloop.service.AuthService;
import com.bookloop.service.BookService;
import com.bookloop.service.BookService.ListingInput;
import com.bookloop.service.BookService.SearchFilters;
import com.bookloop.service.NotificationService;
import com.bookloop.service.WishlistService;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.*;

class SqlServerMarketplaceIT {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));
    private static final SearchFilters NO_FILTERS = new SearchFilters(null, null, null, null, null, null, null);
    private static SessionFactory factory;
    private final List<Integer> userIds = new ArrayList<>();
    private final List<Integer> universityIds = new ArrayList<>();
    private String suffix;
    private University campus;
    private University otherCampus;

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
            campus = new University("Marketplace campus", "m-" + suffix + ".example");
            otherCampus = new University("Other campus", "o-" + suffix + ".example");
            for (University university : List.of(campus, otherCampus)) {
                universities.insert(session, university);
                universityIds.add(university.getUniversityId());
            }
        });
    }

    @AfterEach
    void cleanExactFixtures() {
        factory.inTransaction(session -> {
            if (!userIds.isEmpty()) {
                session.createMutationQuery("delete from Notification n where n.user.userId in :ids")
                        .setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from WishlistItem w where w.user.userId in :ids")
                        .setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from Book b where b.owner.userId in :ids")
                        .setParameterList("ids", userIds).executeUpdate();
                session.createMutationQuery("delete from User u where u.userId in :ids")
                        .setParameterList("ids", userIds).executeUpdate();
            }
            if (!universityIds.isEmpty()) {
                session.createMutationQuery("delete from University u where u.universityId in :ids")
                        .setParameterList("ids", universityIds).executeUpdate();
            }
        });
    }

    @Test
    void creationValidatesPointsAndLeavesNoBookOrAlertOnFailure() {
        Actor seller = actor("seller", campus, true, false);
        Actor watcher = actor("watcher", campus, true, false);
        String title = "Algorithms " + suffix;
        watcher.wishlist().add(watcher.id(), title, "Computing");
        ListingInput input = input(title, Condition.GOOD, Visibility.LOBBY);
        assertThrows(IllegalStateException.class, () -> books(seller, book -> {
            throw new IllegalStateException("Simulated Ollama outage");
        }).create(seller.id(), input));
        assertThrows(IllegalArgumentException.class, () -> books(seller, book -> 101).create(seller.id(), input));
        assertThrows(IllegalArgumentException.class, () -> seller.books().create(seller.id(), input(" ", Condition.GOOD, Visibility.PUBLIC)));
        assertTrue(seller.books().getMyListings(seller.id()).isEmpty());
        assertTrue(watcher.notifications().getNotifications(watcher.id()).isEmpty());

        Book created = seller.books().create(seller.id(), input);
        assertEquals(64, created.getPointValue());
        assertEquals(BookStatus.AVAILABLE, created.getStatus());
        assertEquals(seller.id(), created.getOwner().getUserId());
        assertEquals(1, watcher.notifications().getNotifications(watcher.id()).size());
    }

    @Test
    void editAndSoftDeleteEnforceOwnerReservationAndValuationBoundaries() {
        Actor seller = actor("seller", campus, true, false);
        Actor peer = actor("peer", campus, true, false);
        AtomicInteger calls = new AtomicInteger();
        BookService listings = books(seller, book -> 60 + calls.incrementAndGet());
        String title = "Linear Algebra " + suffix;
        Book created = listings.create(seller.id(), input(title, Condition.GOOD, Visibility.LOBBY));

        assertThrows(SecurityException.class,
                () -> peer.books().edit(peer.id(), created.getBookId(), input(title, Condition.FAIR, Visibility.LOBBY)));
        assertThrows(SecurityException.class, () -> peer.books().delete(peer.id(), created.getBookId()));
        Book visibilityOnly = listings.edit(seller.id(), created.getBookId(), input(title, Condition.GOOD, Visibility.PUBLIC));
        assertEquals(61, visibilityOnly.getPointValue());
        assertEquals(1, calls.get());
        Book changed = listings.edit(seller.id(), created.getBookId(), input(title, Condition.FAIR, Visibility.PUBLIC));
        assertEquals(62, changed.getPointValue());
        assertEquals(2, calls.get());

        setStatus(created.getBookId(), BookStatus.RESERVED);
        assertThrows(IllegalStateException.class,
                () -> listings.edit(seller.id(), created.getBookId(), input(title, Condition.POOR, Visibility.LOBBY)));
        assertThrows(IllegalStateException.class, () -> listings.delete(seller.id(), created.getBookId()));
        assertFalse(listings.isBookAvailable(created.getBookId()));
        assertTrue(listings.getAvailableBooksByOwner(seller.id()).isEmpty());

        setStatus(created.getBookId(), BookStatus.AVAILABLE);
        listings.delete(seller.id(), created.getBookId());
        assertTrue(listings.getBookById(created.getBookId()).isDeleted());
        assertFalse(listings.isBookAvailable(created.getBookId()));
        assertTrue(listings.getMyListings(seller.id()).isEmpty());
        assertTrue(listings.getAvailableBooksByOwner(seller.id()).isEmpty());
        assertFalse(hasBook(peer.books().search(peer.id(), Visibility.PUBLIC, NO_FILTERS), created));
        assertThrows(SecurityException.class, () -> peer.books().getBookById(created.getBookId()));
    }

    @Test
    void stateIsRecheckedAfterValuationWithoutHoldingDatabaseLocks() {
        Actor seller = actor("seller", campus, true, false);
        String title = "Operating Systems " + suffix;
        Book current = seller.books().create(seller.id(), input(title, Condition.GOOD, Visibility.LOBBY));
        BookService stale = books(seller, candidate -> {
            factory.inTransaction(session -> new BookDAO().getByIdForUpdate(session, current.getBookId())
                    .setAuthor("Other Client"));
            return 70;
        });
        assertThrows(IllegalStateException.class,
                () -> stale.edit(seller.id(), current.getBookId(), input(title, Condition.FAIR, Visibility.LOBBY)));
        assertEquals("Other Client", seller.books().getBookById(current.getBookId()).getAuthor());
        BookService suspended = books(seller, draft -> {
            factory.inTransaction(session -> new UserDAO().getByIdForUpdate(session, seller.id()).setSuspended(true));
            return 70;
        });
        assertThrows(SecurityException.class,
                () -> suspended.create(seller.id(), input(title + " retry", Condition.GOOD, Visibility.PUBLIC)));
        assertEquals(1, (int) factory.fromTransaction(session -> new BookDAO().findOwned(session, seller.id()).size()));
    }

    @Test
    void exactScopeAndCombinedSearchFiltersCannotLeakPrivateOrDeletedBooks() {
        Actor seller = actor("seller", campus, true, false);
        Actor peer = actor("peer", campus, true, false);
        Actor outsider = actor("outsider", otherCampus, true, false);
        String title = "Café 100% [Lab] " + suffix;
        Book privateBook = seller.books().create(seller.id(), input(title, Condition.GOOD, Visibility.LOBBY));
        Book publicBook = seller.books().create(seller.id(), input("Public algorithms " + suffix, Condition.FAIR, Visibility.PUBLIC));
        Book privateOther = outsider.books().create(outsider.id(), input(title, Condition.GOOD, Visibility.LOBBY));
        SearchFilters matching = new SearchFilters("100% [Lab] " + suffix, "Lahore", "Gulberg", Condition.GOOD,
                "Computing", 60, 70);
        assertEquals(List.of(privateBook.getBookId()), ids(peer.books().search(peer.id(), Visibility.LOBBY, matching)));
        assertEquals(List.of(privateOther.getBookId()), ids(outsider.books().search(outsider.id(), Visibility.LOBBY, matching)));
        assertEquals(List.of(publicBook.getBookId()), ids(outsider.books().search(outsider.id(), Visibility.PUBLIC,
                new SearchFilters("O'Neil", "Lahore", "Gulberg", Condition.FAIR, "Computing", 64, 64)))
                .stream().filter(id -> id == publicBook.getBookId()).toList());
        assertFalse(hasBook(outsider.books().search(outsider.id(), Visibility.PUBLIC, matching), privateBook));
        assertThrows(SecurityException.class, () -> outsider.books().getBookById(privateBook.getBookId()));
        assertEquals(privateBook.getBookId(), peer.books().getBookById(privateBook.getBookId()).getBookId());
        assertEquals(List.of(publicBook.getBookId()), ids(outsider.books().getAvailableBooksByOwner(seller.id())));
        assertEquals(2, peer.books().getAvailableBooksByOwner(seller.id()).size());
        assertTrue(peer.books().search(peer.id(), Visibility.LOBBY, new SearchFilters(
                suffix, "Karachi", "Gulberg", Condition.GOOD, "Computing", 60, 70)).isEmpty());
        assertTrue(peer.books().search(peer.id(), Visibility.LOBBY, new SearchFilters(
                suffix, "Lahore", "Defence", Condition.GOOD, "Computing", 60, 70)).isEmpty());
        assertTrue(peer.books().search(peer.id(), Visibility.LOBBY, new SearchFilters(
                suffix, "Lahore", "Gulberg", Condition.POOR, "Computing", 60, 70)).isEmpty());
        assertTrue(peer.books().search(peer.id(), Visibility.LOBBY, new SearchFilters(
                suffix, "Lahore", "Gulberg", Condition.GOOD, "Math", 60, 70)).isEmpty());
        assertTrue(peer.books().search(peer.id(), Visibility.LOBBY, new SearchFilters(
                suffix, "Lahore", "Gulberg", Condition.GOOD, "Computing", 65, 70)).isEmpty());
        assertTrue(peer.books().search(peer.id(), Visibility.LOBBY, new SearchFilters(
                suffix, "Lahore", "Gulberg", Condition.GOOD, "Computing", 60, 63)).isEmpty());
        assertTrue(peer.books().search(peer.id(), Visibility.LOBBY, new SearchFilters(
                "' OR 1=1 -- " + suffix, null, null, null, null, null, null)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new SearchFilters(null, null, null, null, null, 90, 10));
        assertThrows(IllegalArgumentException.class, () -> new SearchFilters(null, null, null, null, null, 0, 100));
        assertThrows(IllegalArgumentException.class, () -> new SearchFilters(null, null, null, null, null, 1, 101));
    }

    @Test
    void authenticationIsRequiredAndProtectedReadsRefreshEligibility() {
        Actor unverified = actor("pending", campus, false, false);
        Actor suspended = actor("suspended", campus, true, true);
        Actor viewer = actor("viewer", campus, true, false);
        assertThrows(SecurityException.class, () -> unverified.books().search(unverified.id(), Visibility.PUBLIC, NO_FILTERS));
        assertThrows(SecurityException.class, () -> suspended.books().search(suspended.id(), Visibility.PUBLIC, NO_FILTERS));
        assertThrows(SecurityException.class, () -> viewer.books().search(unverified.id(), Visibility.LOBBY, NO_FILTERS));
        factory.inTransaction(session -> new UserDAO().getByIdForUpdate(session, viewer.id()).setSuspended(true));
        assertThrows(SecurityException.class, () -> viewer.books().search(viewer.id(), Visibility.LOBBY, NO_FILTERS));
        assertThrows(SecurityException.class, () -> viewer.wishlist().getWishlist(viewer.id()));
    }

    @Test
    void wishlistTitleIsTrimmedCaseInsensitiveAndOwned() {
        Actor first = actor("one", campus, true, false);
        Actor second = actor("two", campus, true, false);
        WishlistItem item = first.wishlist().add(first.id(), "  Algorithms " + suffix + " ", "  Computing  ");
        assertEquals("Algorithms " + suffix, item.getTitle());
        assertEquals("Computing", item.getCategory());
        assertThrows(IllegalArgumentException.class,
                () -> first.wishlist().add(first.id(), item.getTitle().toUpperCase(java.util.Locale.ROOT), "Math"));
        assertTrue(second.wishlist().getWishlist(second.id()).getItems().isEmpty());
        assertThrows(SecurityException.class, () -> second.wishlist().getWishlist(first.id()));
        assertThrows(SecurityException.class, () -> second.wishlist().remove(second.id(), item.getItemId()));
        first.wishlist().remove(first.id(), item.getItemId());
        assertTrue(first.wishlist().getWishlist(first.id()).getItems().isEmpty());
    }

    @Test
    void wishlistAlertsAreAtomicScopeAwareDeduplicatedAndOwned() {
        Actor seller = actor("seller", campus, true, false);
        Actor peer = actor("peer", campus, true, false);
        Actor outsider = actor("outsider", otherCampus, true, false);
        Actor suspended = actor("suspended", campus, true, true);
        Actor unverified = actor("pending", campus, false, false);
        Actor nonmatching = actor("unrelated", campus, true, false);
        String title = "Databases " + suffix;
        peer.wishlist().add(peer.id(), " " + title.toUpperCase(java.util.Locale.ROOT) + " ", null);
        outsider.wishlist().add(outsider.id(), title, "Unrelated category");
        nonmatching.wishlist().add(nonmatching.id(), title + " different", null);
        addRawWish(peer.id(), title);
        addRawWish(suspended.id(), title);
        addRawWish(unverified.id(), title);
        Book privateBook = seller.books().create(seller.id(), input(title, Condition.GOOD, Visibility.LOBBY));
        List<Notification> alerts = peer.notifications().getNotifications(peer.id());
        assertEquals(1, alerts.size());
        assertFalse(alerts.get(0).isRead());
        assertTrue(alerts.get(0).getMessage().contains(title));
        assertNotNull(alerts.get(0).getCreatedAt());
        assertTrue(outsider.notifications().getNotifications(outsider.id()).isEmpty());

        seller.books().edit(seller.id(), privateBook.getBookId(), input(title, Condition.GOOD, Visibility.PUBLIC));
        assertEquals(1, peer.notifications().getNotifications(peer.id()).size());
        assertTrue(outsider.notifications().getNotifications(outsider.id()).isEmpty());
        seller.books().create(seller.id(), input(title, Condition.FAIR, Visibility.PUBLIC));
        assertEquals(2, peer.notifications().getNotifications(peer.id()).size());
        assertEquals(1, outsider.notifications().getNotifications(outsider.id()).size());
        assertTrue(nonmatching.notifications().getNotifications(nonmatching.id()).isEmpty());
        factory.inTransaction(session -> {
            assertTrue(new NotificationDAO().findByUser(session, suspended.id()).isEmpty());
            assertTrue(new NotificationDAO().findByUser(session, unverified.id()).isEmpty());
        });

        int alertId = alerts.get(0).getNotificationId();
        assertThrows(SecurityException.class, () -> outsider.notifications().getNotifications(peer.id()));
        assertThrows(SecurityException.class, () -> outsider.notifications().markRead(outsider.id(), alertId));
        peer.notifications().markRead(peer.id(), alertId);
        assertTrue(peer.notifications().getNotifications(peer.id()).stream()
                .anyMatch(alert -> alert.getNotificationId() == alertId && alert.isRead()));
    }

    private Actor actor(String name, University university, boolean verified, boolean suspended) {
        Member member = factory.fromTransaction(session -> {
            Member stored = new Member(name, name + "@" + university.getEmailDomain(), HASH,
                    session.getReference(University.class, university.getUniversityId()));
            stored.setCity("Lahore");
            stored.setArea("Gulberg");
            stored.setVerified(verified);
            stored.setSuspended(suspended);
            new UserDAO().insert(session, stored);
            return stored;
        });
        userIds.add(member.getUserId());
        AuthService auth = new AuthService(factory, (address, code) -> {
            throw new AssertionError("The marketplace fixture should not send email");
        }, Clock.systemUTC());
        if (verified && !suspended) {
            auth.login(member.getEmail(), PASSWORD);
        }
        return new Actor(member.getUserId(), auth, new BookService(factory, auth, book -> 64, Clock.systemUTC()),
                new WishlistService(factory, auth), new NotificationService(factory, auth));
    }

    private static BookService books(Actor actor, ToIntFunction<Book> valuation) {
        return new BookService(factory, actor.auth(), valuation, Clock.systemUTC());
    }

    private static ListingInput input(String title, Condition condition, Visibility visibility) {
        return new ListingInput(title, "O'Neil", "Computing", condition, visibility);
    }

    private static List<Integer> ids(List<Book> books) {
        return books.stream().map(Book::getBookId).toList();
    }

    private static boolean hasBook(List<Book> books, Book target) {
        return ids(books).contains(target.getBookId());
    }

    private static void setStatus(int id, BookStatus status) {
        factory.inTransaction(session -> new BookDAO().getByIdForUpdate(session, id).setStatus(status));
    }

    private static void addRawWish(int memberId, String title) {
        factory.inTransaction(session -> new WishlistDAO().insert(session,
                new WishlistItem(session.getReference(Member.class, memberId), title, null)));
    }

    private record Actor(int id, AuthService auth, BookService books, WishlistService wishlist,
                         NotificationService notifications) {
    }
}
