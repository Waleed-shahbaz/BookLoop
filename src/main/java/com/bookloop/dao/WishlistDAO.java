package com.bookloop.dao;

import java.util.List;
import java.util.Locale;

import com.bookloop.model.WishlistItem;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class WishlistDAO {
    public void insert(Session session, WishlistItem entity) {
        session.persist(entity);
    }

    public WishlistItem getById(Session session, int id) {
        return DaoLookup.require(session, WishlistItem.class, id, LockMode.NONE);
    }

    public List<WishlistItem> findByUser(Session session, int userId) {
        return session.createSelectionQuery("""
                from WishlistItem w where w.user.userId = :userId order by w.itemId
                """, WishlistItem.class)
                .setParameter("userId", userId)
                .getResultList();
    }

    public List<WishlistItem> findByTitle(Session session, String title) {
        return session.createSelectionQuery("""
                select w from WishlistItem w join fetch w.user recipient left join fetch recipient.university
                where lower(w.title) = :title
                """, WishlistItem.class)
                .setParameter("title", title.strip().toLowerCase(Locale.ROOT))
                .getResultList();
    }

    public boolean containsTitle(Session session, int userId, String title) {
        return !session.createSelectionQuery("""
                select w.itemId from WishlistItem w
                where w.user.userId = :userId and lower(w.title) = :title
                """, Integer.class).setParameter("userId", userId)
                .setParameter("title", title.strip().toLowerCase(Locale.ROOT))
                .setMaxResults(1).getResultList().isEmpty();
    }

    public void remove(Session session, int id) {
        session.remove(getById(session, id));
    }
}
