package com.bookloop.dao;

import java.util.NoSuchElementException;

import org.hibernate.LockMode;
import org.hibernate.Session;

final class DaoLookup {
    private DaoLookup() {
    }

    static <T> T require(Session session, Class<T> type, int id, LockMode lockMode) {
        if (id < 1) {
            throw new IllegalArgumentException("Expected a positive " + type.getSimpleName() + " ID");
        }
        T entity = session.find(type, id, lockMode);
        if (entity == null) {
            throw new NoSuchElementException(type.getSimpleName() + " " + id + " was not found");
        }
        return entity;
    }
}
