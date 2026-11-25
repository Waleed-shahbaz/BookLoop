package com.bookloop.dao;

import java.util.List;

import com.bookloop.model.Book;
import com.bookloop.model.TradeProposal;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class ProposalDAO {
    public void insert(Session session, TradeProposal entity) {
        session.persist(entity);
    }

    public TradeProposal getById(Session session, int id) {
        return DaoLookup.require(session, TradeProposal.class, id, LockMode.NONE);
    }

    public TradeProposal getByIdForUpdate(Session session, int id) {
        return DaoLookup.require(session, TradeProposal.class, id, LockMode.PESSIMISTIC_WRITE);
    }

    public List<TradeProposal> findByMember(Session session, int memberId) {
        return session.createSelectionQuery("""
                from TradeProposal p where p.seeker.userId = :memberId or p.originalOwner.userId = :memberId
                order by p.createdAt desc, p.proposalId desc
                """, TradeProposal.class)
                .setParameter("memberId", memberId)
                .getResultList();
    }

    public List<Book> findOfferedBooks(Session session, int proposalId) {
        return List.copyOf(getById(session, proposalId).getOfferedBooks());
    }
}
