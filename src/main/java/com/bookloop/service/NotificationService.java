package com.bookloop.service;

import java.util.List;

import com.bookloop.dao.NotificationDAO;
import com.bookloop.model.Notification;
import org.hibernate.SessionFactory;

public final class NotificationService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final NotificationDAO notifications = new NotificationDAO();

    public NotificationService(SessionFactory factory, AuthService auth) {
        this.factory = factory;
        this.auth = auth;
    }

    public List<Notification> getNotifications(int actorId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            return notifications.findByUser(session, actorId);
        });
    }

    public void markRead(int actorId, int notificationId) {
        factory.inTransaction(session -> {
            auth.requireMember(session, actorId, true);
            Notification alert = notifications.getById(session, notificationId);
            if (alert.getUser().getUserId() != actorId) {
                throw new SecurityException("You may update only your own notifications");
            }
            alert.setRead(true);
        });
    }
}
