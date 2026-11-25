package com.bookloop.dao;

import java.util.List;

import com.bookloop.model.Notification;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class NotificationDAO {
    public void insert(Session session, Notification entity) {
        session.persist(entity);
    }

    public Notification getById(Session session, int id) {
        return DaoLookup.require(session, Notification.class, id, LockMode.NONE);
    }

    public List<Notification> findByUser(Session session, int userId) {
        return session.createSelectionQuery("""
                from Notification n where n.user.userId = :userId order by n.createdAt desc, n.notificationId desc
                """, Notification.class)
                .setParameter("userId", userId)
                .getResultList();
    }
}
