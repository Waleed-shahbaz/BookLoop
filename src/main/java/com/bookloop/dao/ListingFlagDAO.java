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
}
