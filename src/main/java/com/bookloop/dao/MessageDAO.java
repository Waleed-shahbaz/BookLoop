package com.bookloop.dao;

import java.util.List;

import com.bookloop.model.Message;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class MessageDAO {
    public void insert(Session session, Message entity) {
        session.persist(entity);
    }

    public Message getById(Session session, int id) {
        return DaoLookup.require(session, Message.class, id, LockMode.NONE);
    }

    public List<Message> findByProposalAfter(Session session, int proposalId, int lastMessageId) {
        return session.createSelectionQuery("""
                from Message m join fetch m.sender where m.proposal.proposalId = :proposalId
                and m.messageId > :lastMessageId order by m.messageId
                """, Message.class)
                .setParameter("proposalId", proposalId)
                .setParameter("lastMessageId", lastMessageId)
                .getResultList();
    }
}
