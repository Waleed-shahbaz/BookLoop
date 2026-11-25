package com.bookloop.dao;

import java.util.Locale;
import java.util.Optional;

import com.bookloop.model.User;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class UserDAO {
    public void insert(Session session, User entity) {
        session.persist(entity);
    }

    public User getById(Session session, int id) {
        return DaoLookup.require(session, User.class, id, LockMode.NONE);
    }

    public User getByIdForUpdate(Session session, int id) {
        return DaoLookup.require(session, User.class, id, LockMode.PESSIMISTIC_WRITE);
    }

    public Optional<User> findByEmail(Session session, String email) {
        return session.createSelectionQuery("from User u where u.email = :email", User.class)
                .setParameter("email", email.strip().toLowerCase(Locale.ROOT))
                .uniqueResultOptional();
    }
}
