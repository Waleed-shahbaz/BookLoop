package com.bookloop.dao;

import java.util.List;
import java.util.Optional;

import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class ExchangeDAO {
    public void insert(Session session, Exchange entity) {
        session.persist(entity);
    }

    public Exchange getById(Session session, int id) {
        return DaoLookup.require(session, Exchange.class, id, LockMode.NONE);
    }

    public Exchange getByIdForUpdate(Session session, int id) {
        return DaoLookup.require(session, Exchange.class, id, LockMode.PESSIMISTIC_WRITE);
    }

    public Optional<Exchange> findByProposal(Session session, int proposalId) {
        return session.createSelectionQuery("from Exchange e where e.proposal.proposalId = :proposalId", Exchange.class)
                .setParameter("proposalId", proposalId)
                .uniqueResultOptional();
    }

    public List<Exchange> findByMember(Session session, int memberId) {
        return session.createSelectionQuery("""
                from Exchange e join fetch e.proposal p
                where p.originalOwner.userId = :memberId or p.seeker.userId = :memberId
                order by e.exchangeId desc
                """, Exchange.class)
                .setParameter("memberId", memberId)
                .getResultList();
    }

    public List<Exchange> findByStatus(Session session, ExchangeStatus status) {
        return session.createSelectionQuery("from Exchange e where e.status = :status order by e.exchangeId", Exchange.class)
                .setParameter("status", status)
                .getResultList();
    }
}
