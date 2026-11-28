package com.bookloop.notification;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

import com.bookloop.dao.NotificationDAO;
import com.bookloop.dao.WishlistDAO;
import com.bookloop.model.Book;
import com.bookloop.model.Member;
import com.bookloop.model.Notification;
import com.bookloop.model.WishlistItem;
import com.bookloop.service.AuthService;
import org.hibernate.Session;

public final class WishlistObserver {
    private final WishlistDAO wishlist = new WishlistDAO();
    private final NotificationDAO notifications = new NotificationDAO();

    public void onBookListed(Session session, Book book, LocalDateTime createdAtUtc) {
        int university = book.getOwner().getUniversity().getUniversityId();
        Set<Integer> notified = new HashSet<>();
        for (WishlistItem item : wishlist.findByTitle(session, book.getTitle())) {
            Member recipient = item.getUser();
            if (recipient.getUserId() != book.getOwner().getUserId()
                    && AuthService.isVisibleTo(recipient, book.getVisibility(), university)
                    && notified.add(recipient.getUserId())) {
                String message = "Wishlist match: " + book.getTitle() + " (#" + book.getBookId() + ")";
                notifications.insert(session, new Notification(recipient, message, createdAtUtc));
            }
        }
    }
}
