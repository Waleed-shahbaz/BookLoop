package com.bookloop.service;

import com.bookloop.dao.WishlistDAO;
import com.bookloop.model.Member;
import com.bookloop.model.Wishlist;
import com.bookloop.model.WishlistItem;
import org.hibernate.SessionFactory;

public final class WishlistService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final WishlistDAO wishlist = new WishlistDAO();

    public WishlistService(SessionFactory factory, AuthService auth) {
        this.factory = factory;
        this.auth = auth;
    }

    public Wishlist getWishlist(int actorId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            return new Wishlist(wishlist.findByUser(session, actorId));
        });
    }

    public WishlistItem add(int actorId, String title, String category) {
        return factory.fromTransaction(session -> {
            Member actor = auth.requireMember(session, actorId, true);
            WishlistItem item = new WishlistItem(actor, title, category);
            if (wishlist.containsTitle(session, actorId, item.getTitle())) {
                throw new IllegalArgumentException("This title is already on your wishlist");
            }
            wishlist.insert(session, item);
            return item;
        });
    }

    public void remove(int actorId, int itemId) {
        factory.inTransaction(session -> {
            auth.requireMember(session, actorId, true);
            WishlistItem item = wishlist.getById(session, itemId);
            if (item.getUser().getUserId() != actorId) {
                throw new SecurityException("You may remove only your own wishlist items");
            }
            session.remove(item);
        });
    }
}
