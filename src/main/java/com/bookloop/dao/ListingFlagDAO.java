package com.bookloop.dao;

import java.util.List;

import com.bookloop.model.FlagStatus;
import com.bookloop.model.ListingFlag;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class ListingFlagDAO {
    public void insert(Session session, ListingFlag entity) {
        session.persist(entity);
    }

    public ListingFlag getById(Session session, int id) {
        return DaoLookup.require(session, ListingFlag.class, id, LockMode.NONE);
    }

    public List<ListingFlag> findByStatus(Session session, FlagStatus status) {
        return session.createSelectionQuery("from ListingFlag f where f.status = :status order by f.flagId", ListingFlag.class)
                .setParameter("status", status)
                .getResultList();
    }

    public ListingFlag getByIdForUpdate(Session session, int id) {
        return DaoLookup.require(session, ListingFlag.class, id, LockMode.PESSIMISTIC_WRITE);
    }

    public boolean existsPending(Session session, int reporterId, int bookId) {
        return session.createSelectionQuery("""
                select count(f) from ListingFlag f
                where f.reporter.userId = :reporterId and f.book.bookId = :bookId and f.status = :status
                """, Long.class)
                .setParameter("reporterId", reporterId)
                .setParameter("bookId", bookId)
                .setParameter("status", FlagStatus.PENDING)
                .getSingleResult() > 0;
    }
}
