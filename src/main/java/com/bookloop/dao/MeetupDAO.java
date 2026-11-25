package com.bookloop.dao;

import java.util.List;
import java.util.Optional;

import com.bookloop.model.Meetup;
import com.bookloop.model.MeetupStatus;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class MeetupDAO {
    public void insert(Session session, Meetup entity) {
        session.persist(entity);
    }

    public Meetup getById(Session session, int id) {
        return DaoLookup.require(session, Meetup.class, id, LockMode.NONE);
    }

    public List<Meetup> findByExchange(Session session, int exchangeId) {
        return session.createSelectionQuery("""
                from Meetup m where m.exchange.exchangeId = :exchangeId order by m.meetTime desc, m.meetupId desc
                """, Meetup.class)
                .setParameter("exchangeId", exchangeId)
                .getResultList();
    }

    public Optional<Meetup> findAccepted(Session session, int exchangeId) {
        return session.createSelectionQuery("""
                from Meetup m where m.exchange.exchangeId = :exchangeId and m.status = :status
                """, Meetup.class)
                .setParameter("exchangeId", exchangeId)
                .setParameter("status", MeetupStatus.ACCEPTED)
                .uniqueResultOptional();
    }
}
