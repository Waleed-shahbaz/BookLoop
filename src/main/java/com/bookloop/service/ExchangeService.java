package com.bookloop.service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.bookloop.dao.ExchangeDAO;
import com.bookloop.model.Book;
import com.bookloop.model.Exchange;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.User;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;

public final class ExchangeService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final ExchangeDAO exchangeDao = new ExchangeDAO();

    public ExchangeService(SessionFactory factory, AuthService auth) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
    }

    public Exchange getExchangeById(int exchangeId) {
        User current = auth.getCurrentUser();
        return factory.fromTransaction(session -> {
            Exchange exchange = exchangeDao.getById(session, exchangeId);
            TradeService.requireParticipantOrAdmin(current, exchange.getProposal());
            initializeExchange(exchange);
            return exchange;
        });
    }

    public Exchange getExchangeById(int exchangeId, int actorId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            Exchange exchange = exchangeDao.getById(session, exchangeId);
            TradeProposal proposal = exchange.getProposal();
            int seekerId = proposal.getSeeker().getUserId();
            int ownerId = proposal.getOriginalOwner().getUserId();
            if (actorId != seekerId && actorId != ownerId) {
                throw new SecurityException("You are not an authorized participant in this exchange");
            }
            initializeExchange(exchange);
            return exchange;
        });
    }

    public Optional<Exchange> getExchangeByProposal(int proposalId) {
        User current = auth.getCurrentUser();
        return factory.fromTransaction(session -> {
            Optional<Exchange> opt = exchangeDao.findByProposal(session, proposalId);
            opt.ifPresent(e -> TradeService.requireParticipantOrAdmin(current, e.getProposal()));
            opt.ifPresent(ExchangeService::initializeExchange);
            return opt;
        });
    }

    public List<Exchange> getExchangesByMember(int memberId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, memberId, false);
            List<Exchange> exchanges = exchangeDao.findByMember(session, memberId);
            for (Exchange e : exchanges) {
                initializeExchange(e);
            }
            return exchanges;
        });
    }

    private static void initializeExchange(Exchange exchange) {
        Hibernate.initialize(exchange.getProposal());
        TradeProposal proposal = exchange.getProposal();
        Hibernate.initialize(proposal.getSeeker());
        Hibernate.initialize(proposal.getSeeker().getUniversity());
        Hibernate.initialize(proposal.getOriginalOwner());
        Hibernate.initialize(proposal.getOriginalOwner().getUniversity());
        Hibernate.initialize(proposal.getRequestedBook());
        Hibernate.initialize(proposal.getOfferedBooks());
        for (Book b : proposal.getOfferedBooks()) {
            Hibernate.initialize(b.getOwner());
            Hibernate.initialize(b.getOwner().getUniversity());
        }
    }
}
