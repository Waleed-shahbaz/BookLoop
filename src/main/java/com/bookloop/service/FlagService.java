package com.bookloop.service;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Consumer;

import com.bookloop.dao.BookDAO;
import com.bookloop.dao.ListingFlagDAO;
import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.FlagStatus;
import com.bookloop.model.ListingFlag;
import com.bookloop.model.Member;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;

public final class FlagService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final ListingFlagDAO flags = new ListingFlagDAO();
    private final BookDAO books = new BookDAO();

    public FlagService(SessionFactory factory, AuthService auth) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
    }

    public ListingFlag flagListing(int reporterId, int bookId, String reason) {
        return factory.fromTransaction(session -> {
            Member reporter = auth.requireMember(session, reporterId, false);
            Book book = books.getById(session, bookId);
            if (book.isDeleted()) {
                throw new NoSuchElementException("Book " + bookId + " was not found");
            }
            if (!AuthService.isVisibleTo(reporter, book.getVisibility(), book.getOwner().getUniversity().getUniversityId())) {
                throw new SecurityException("This listing is outside your access");
            }
            if (book.getOwner().getUserId() == reporterId) {
                throw new IllegalArgumentException("You cannot flag your own listing");
            }
            if (flags.existsPending(session, reporterId, bookId)) {
                throw new IllegalStateException("You already have a pending flag on this listing");
            }
            ListingFlag flag = new ListingFlag(book, reporter, reason);
            flags.insert(session, flag);
            return flag;
        });
    }

    public List<ListingFlag> getPendingFlags(int adminId) {
        auth.requireAdministrator(adminId);
        return factory.fromTransaction(session -> {
            List<ListingFlag> pending = flags.findByStatus(session, FlagStatus.PENDING);
            for (ListingFlag f : pending) {
                Hibernate.initialize(f.getBook());
                Hibernate.initialize(f.getBook().getOwner());
                Hibernate.initialize(f.getReporter());
            }
            return pending;
        });
    }

    public void correctListing(int flagId, int adminId, Condition condition, int pointValue, String resolution) {
        Objects.requireNonNull(condition, "Condition is required");
        resolve(flagId, adminId, resolution, FlagStatus.RESOLVED, true, book -> {
            book.setCondition(condition);
            book.setPointValue(pointValue);
        });
    }

    public void removeListing(int flagId, int adminId, String resolution) {
        resolve(flagId, adminId, resolution, FlagStatus.RESOLVED, true, book -> book.setDeleted(true));
    }

    public void dismissFlag(int flagId, int adminId, String resolution) {
        resolve(flagId, adminId, resolution, FlagStatus.DISMISSED, false, book -> { });
    }

    private void resolve(int flagId, int adminId, String resolution, FlagStatus outcome,
                         boolean changesBook, Consumer<Book> change) {
        auth.requireAdministrator(adminId);
        if (resolution == null || resolution.isBlank() || resolution.strip().length() > 255) {
            throw new IllegalArgumentException("Resolution must contain 1 to 255 characters");
        }
        factory.inTransaction(session -> {
            ListingFlag flag = flags.getByIdForUpdate(session, flagId);
            if (flag.getStatus() != FlagStatus.PENDING) {
                throw new IllegalStateException("Only pending flags can be resolved");
            }
            if (changesBook) {
                Book book = books.getByIdForUpdate(session, flag.getBook().getBookId());
                if (book.getStatus() == BookStatus.RESERVED) {
                    throw new IllegalStateException("Reserved listings cannot be changed");
                }
                if (book.isDeleted()) {
                    throw new IllegalStateException("Listing is already removed");
                }
                change.accept(book);
            }
            flag.setStatus(outcome);
            flag.setResolution(resolution);
        });
    }
}
