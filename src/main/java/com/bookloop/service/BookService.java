package com.bookloop.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.ToIntFunction;

import com.bookloop.dao.BookDAO;
import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Member;
import com.bookloop.model.Visibility;
import com.bookloop.notification.WishlistObserver;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;

public final class BookService {
    public static final int SEARCH_LIMIT = 100;

    private final SessionFactory factory;
    private final AuthService auth;
    private final ToIntFunction<Book> valuation;
    private final Clock clock;
    private final BookDAO books = new BookDAO();
    private final WishlistObserver wishes = new WishlistObserver();

    public BookService(SessionFactory factory, AuthService auth, ToIntFunction<Book> valuation, Clock clock) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
        this.valuation = Objects.requireNonNull(valuation);
        this.clock = Objects.requireNonNull(clock);
    }

    public record ListingInput(String title, String author, String category, Condition condition, Visibility visibility) {
        private Book draft(Member owner) {
            return new Book(owner, title, author, category, condition, 1, visibility);
        }
    }

    public record SearchFilters(String keyword, String city, String area, Condition condition,
                                String category, Integer minPoints, Integer maxPoints) {
        public SearchFilters {
            checkLength(keyword, 150, "Search text");
            checkLength(city, 50, "City");
            checkLength(area, 50, "Area");
            checkLength(category, 50, "Category");
            if (outsideRange(minPoints) || outsideRange(maxPoints)
                    || (minPoints != null && maxPoints != null && minPoints > maxPoints)) {
                throw new IllegalArgumentException("Use a point range between 1 and 100 with minimum at most maximum");
            }
        }

        private static void checkLength(String value, int length, String field) {
            if (value != null && value.strip().length() > length) {
                throw new IllegalArgumentException(field + " must contain at most " + length + " characters");
            }
        }

        private static boolean outsideRange(Integer points) {
            return points != null && (points < 1 || points > 100);
        }
    }

    public Book create(int actorId, ListingInput input) {
        Member member = factory.fromTransaction(session -> auth.requireMember(session, actorId, false));
        Book draft = Objects.requireNonNull(input).draft(member);
        draft.setPointValue(valuation.applyAsInt(draft));

        return factory.fromTransaction(session -> {
            draft.setOwner(auth.requireMember(session, actorId, true));
            books.insert(session, draft);
            wishes.onBookListed(session, draft, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
            return loadForDisplay(draft);
        });
    }

    public Book edit(int actorId, int bookId, ListingInput input) {
        EditDraft edit = factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            Book current = ownedEditable(books.getById(session, bookId), actorId);
            return new EditDraft(ListingSnapshot.of(current), Objects.requireNonNull(input).draft(current.getOwner()));
        });
        int points = edit.before().matchesValuationInputs(edit.draft())
                ? edit.before().points() : valuation.applyAsInt(edit.draft());
        edit.draft().setPointValue(points);

        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, true);
            Book current = ownedEditable(books.getByIdForUpdate(session, bookId), actorId);
            if (!edit.before().equals(ListingSnapshot.of(current))) {
                throw new IllegalStateException("The listing changed while you were editing. Reload it and retry.");
            }
            Book draft = edit.draft();
            current.setTitle(draft.getTitle());
            current.setAuthor(draft.getAuthor());
            current.setCategory(draft.getCategory());
            current.setCondition(draft.getCondition());
            current.setVisibility(draft.getVisibility());
            current.setPointValue(draft.getPointValue());
            return loadForDisplay(current);
        });
    }

    public void delete(int actorId, int bookId) {
        factory.inTransaction(session -> {
            auth.requireMember(session, actorId, true);
            ownedEditable(books.getByIdForUpdate(session, bookId), actorId).setDeleted(true);
        });
    }

    public List<Book> getMyListings(int actorId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            return books.findOwned(session, actorId);
        });
    }

    public List<Book> search(int actorId, Visibility scope, SearchFilters filters) {
        Objects.requireNonNull(filters);
        return factory.fromTransaction(session -> {
            Member actor = auth.requireMember(session, actorId, false);
            return books.search(session, scope, actor.getUniversity().getUniversityId(), filters.keyword(),
                    filters.city(), filters.area(), filters.condition(), filters.category(),
                    filters.minPoints(), filters.maxPoints(), SEARCH_LIMIT);
        });
    }

    public Book getBookById(int bookId) {
        return factory.fromTransaction(session -> {
            Member actor = auth.requireMember(session);
            Book book = books.getById(session, bookId);
            if (!canRead(actor, book)) {
                throw new SecurityException("This listing is outside your access");
            }
            return loadForDisplay(book);
        });
    }

    public List<Book> getAvailableBooksByOwner(int ownerId) {
        if (ownerId < 1) {
            throw new IllegalArgumentException("A positive owner ID is required");
        }
        return factory.fromTransaction(session -> {
            Member actor = auth.requireMember(session);
            return books.findVisibleAvailableByOwner(session, ownerId, actor.getUserId(),
                    actor.getUniversity().getUniversityId());
        });
    }

    public boolean isBookAvailable(int bookId) {
        try {
            Book book = getBookById(bookId);
            return !book.isDeleted() && book.getStatus() == BookStatus.AVAILABLE;
        } catch (NoSuchElementException | SecurityException absent) {
            return false;
        }
    }

    private static boolean canRead(Member actor, Book book) {
        return book.getOwner().getUserId() == actor.getUserId()
                || (!book.isDeleted() && AuthService.isVisibleTo(actor, book.getVisibility(),
                        book.getOwner().getUniversity().getUniversityId()));
    }

    private static Book ownedEditable(Book book, int actorId) {
        if (book.getOwner().getUserId() != actorId) {
            throw new SecurityException("Only the owner may change this listing");
        }
        if (book.isDeleted() || book.getStatus() != BookStatus.AVAILABLE) {
            throw new IllegalStateException("Only available listings can be changed");
        }
        return book;
    }

    private static Book loadForDisplay(Book book) {
        Hibernate.initialize(book.getOwner());
        Hibernate.initialize(book.getOwner().getUniversity());
        return book;
    }

    private record EditDraft(ListingSnapshot before, Book draft) {
    }

    private record ListingSnapshot(String title, String author, String category, Condition condition,
                                   Visibility visibility, int points) {
        static ListingSnapshot of(Book book) {
            return new ListingSnapshot(book.getTitle(), book.getAuthor(), book.getCategory(),
                    book.getCondition(), book.getVisibility(), book.getPointValue());
        }

        boolean matchesValuationInputs(Book book) {
            return title.equals(book.getTitle()) && author.equals(book.getAuthor()) && category.equals(book.getCategory())
                    && condition == book.getCondition();
        }
    }
}
