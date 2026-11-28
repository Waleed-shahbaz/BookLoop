package com.bookloop.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

import com.bookloop.dao.MessageDAO;
import com.bookloop.dao.ProposalDAO;
import com.bookloop.model.Member;
import com.bookloop.model.Message;
import com.bookloop.model.TradeProposal;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;

public final class MessageService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final Clock clock;
    private final MessageDAO messageDao = new MessageDAO();
    private final ProposalDAO proposalDao = new ProposalDAO();

    public MessageService(SessionFactory factory, AuthService auth, Clock clock) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
        this.clock = Objects.requireNonNull(clock);
    }

    public Message sendMessage(int proposalId, int senderId, String content) {
        Objects.requireNonNull(content, "Message content is required");
        if (content.strip().isEmpty()) {
            throw new IllegalArgumentException("Message content cannot be blank");
        }

        return factory.fromTransaction(session -> {
            Member sender = auth.requireMember(session, senderId, false);
            TradeProposal proposal = proposalDao.getById(session, proposalId);

            int seekerId = proposal.getSeeker().getUserId();
            int ownerId = proposal.getOriginalOwner().getUserId();
            if (senderId != seekerId && senderId != ownerId) {
                throw new SecurityException("Only proposal participants can send messages");
            }

            LocalDateTime nowUtc = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            Message message = new Message(proposal, sender, content.strip(), nowUtc);
            messageDao.insert(session, message);

            initializeMessage(message);
            return message;
        });
    }

    public List<Message> getMessages(int proposalId, int actorId, int lastMessageId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            TradeProposal proposal = proposalDao.getById(session, proposalId);

            int seekerId = proposal.getSeeker().getUserId();
            int ownerId = proposal.getOriginalOwner().getUserId();
            if (actorId != seekerId && actorId != ownerId) {
                throw new SecurityException("Only proposal participants can view messages");
            }

            List<Message> messages = messageDao.findByProposalAfter(session, proposalId, lastMessageId);
            for (Message m : messages) {
                initializeMessage(m);
            }
            return messages;
        });
    }

    private static void initializeMessage(Message message) {
        Hibernate.initialize(message.getSender());
        Hibernate.initialize(message.getSender().getUniversity());
        Hibernate.initialize(message.getProposal());
    }
}
