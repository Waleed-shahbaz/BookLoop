package com.bookloop.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

import com.bookloop.dao.BookDAO;
import com.bookloop.dao.ExchangeDAO;
import com.bookloop.dao.MeetupDAO;
import com.bookloop.dao.UserDAO;
import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.Meetup;
import com.bookloop.model.Member;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.User;
import com.bookloop.model.Visibility;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;

public final class ExchangeService {
    private static final BigDecimal TRUST_STEP = new BigDecimal("0.10");
    private static final BigDecimal TRUST_MAX = new BigDecimal("5.00");

    private final SessionFactory factory;
    private final AuthService auth;
    private final Clock clock;
    private final ExchangeDAO exchangeDao = new ExchangeDAO();
    private final MeetupDAO meetupDao = new MeetupDAO();
    private final BookDAO bookDao = new BookDAO();
    private final UserDAO userDao = new UserDAO();
    private final ObjectMapper json = new ObjectMapper();

    public ExchangeService(SessionFactory factory, AuthService auth, Clock clock) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
        this.clock = Objects.requireNonNull(clock);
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

    /** Records one participant's handover confirmation; completes the exchange when both have confirmed. */
    public Exchange confirmHandover(int exchangeId, int memberId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, memberId, false);
            Exchange exchange = exchangeDao.getByIdForUpdate(session, exchangeId);
            TradeProposal proposal = exchange.getProposal();
            boolean seeker = proposal.getSeeker().getUserId() == memberId;
            if (!seeker && proposal.getOriginalOwner().getUserId() != memberId) {
                throw new SecurityException("You are not an authorized participant in this exchange");
            }
            if (exchange.getStatus() == ExchangeStatus.COMPLETED) {
                initializeExchange(exchange);
                return exchange;
            }
            if (exchange.getStatus() != ExchangeStatus.ACTIVE) {
                throw new IllegalStateException("Only active exchanges can be confirmed");
            }
            if (meetupDao.findAccepted(session, exchangeId).isEmpty()) {
                throw new IllegalStateException("An accepted meetup is required before confirming handover");
            }
            if (seeker) {
                exchange.setSeekerConfirmed(true);
            } else {
                exchange.setOwnerConfirmed(true);
            }
            if (exchange.isSeekerConfirmed() && exchange.isOwnerConfirmed()) {
                completeExchange(session, exchange);
            }
            initializeExchange(exchange);
            return exchange;
        });
    }

    private void completeExchange(Session session, Exchange exchange) {
        if (exchange.getStatus() != ExchangeStatus.ACTIVE) {
            throw new IllegalStateException("Exchange is not active");
        }
        TradeProposal proposal = exchange.getProposal();
        Map<Integer, Member> users = lockUsers(session, proposal);
        Map<Integer, Book> books = lockBooks(session, proposal);
        Member seeker = users.get(proposal.getSeeker().getUserId());
        Member owner = users.get(proposal.getOriginalOwner().getUserId());

        books.get(proposal.getRequestedBook().getBookId()).setOwner(seeker);
        for (Book offered : proposal.getOfferedBooks()) {
            books.get(offered.getBookId()).setOwner(owner);
        }
        for (Book book : books.values()) {
            book.setStatus(BookStatus.AVAILABLE);
            book.setVisibility(Visibility.LOBBY);
        }
        seeker.setTrustRating(seeker.getTrustRating().add(TRUST_STEP).min(TRUST_MAX));
        owner.setTrustRating(owner.getTrustRating().add(TRUST_STEP).min(TRUST_MAX));
        exchange.setStatus(ExchangeStatus.COMPLETED);
        exchange.setCompletedAt(now());
    }

    public void freezeExchange(int exchangeId, int adminId) {
        auth.requireAdministrator(adminId);
        factory.inTransaction(session -> {
            Exchange exchange = exchangeDao.getByIdForUpdate(session, exchangeId);
            if (exchange.getStatus() != ExchangeStatus.ACTIVE && exchange.getStatus() != ExchangeStatus.NO_SHOW) {
                throw new IllegalStateException("Only active or no-show exchanges can be frozen");
            }
            exchange.setStatus(ExchangeStatus.FROZEN);
        });
    }

    /** Reverses the stored settlement once, releases the books and cancels. Fails whole if the payer lacks points. */
    public void cancelExchange(int exchangeId, int adminId) {
        auth.requireAdministrator(adminId);
        factory.inTransaction(session -> {
            Exchange exchange = exchangeDao.getByIdForUpdate(session, exchangeId);
            if (exchange.getStatus() != ExchangeStatus.NO_SHOW && exchange.getStatus() != ExchangeStatus.FROZEN) {
                throw new IllegalStateException("Only no-show or frozen exchanges can be cancelled");
            }
            TradeProposal proposal = exchange.getProposal();
            Map<Integer, Member> users = lockUsers(session, proposal);
            Map<Integer, Book> books = lockBooks(session, proposal);
            Member seeker = users.get(proposal.getSeeker().getUserId());
            Member owner = users.get(proposal.getOriginalOwner().getUserId());

            int settlement = exchange.getSettlementAmount();
            if (owner.getPoints() - settlement < 0 || seeker.getPoints() + settlement < 0) {
                throw new IllegalStateException("The refund payer has insufficient points; exchange stays unchanged");
            }
            seeker.setPoints(seeker.getPoints() + settlement);
            owner.setPoints(owner.getPoints() - settlement);
            for (Book book : books.values()) {
                book.setStatus(BookStatus.AVAILABLE);
            }
            exchange.setStatus(ExchangeStatus.CANCELLED);
        });
    }

    /** Marks ACTIVE exchanges past their 24 h handover deadline as NO_SHOW; returns how many changed. */
    public int flagOverdueExchanges() {
        return factory.fromTransaction(session -> {
            LocalDateTime now = now();
            int flagged = 0;
            for (Exchange exchange : exchangeDao.findByStatus(session, ExchangeStatus.ACTIVE)) {
                if ((exchange.isOwnerConfirmed() && exchange.isSeekerConfirmed())
                        || !deadline(session, exchange).isBefore(now)) {
                    continue;
                }
                exchange = exchangeDao.getByIdForUpdate(session, exchange.getExchangeId());
                if (exchange.getStatus() == ExchangeStatus.ACTIVE) {
                    exchange.setStatus(ExchangeStatus.NO_SHOW);
                    flagged++;
                }
            }
            return flagged;
        });
    }

    public List<Exchange> getExchangesByStatus(int adminId, ExchangeStatus status) {
        auth.requireAdministrator(adminId);
        Objects.requireNonNull(status, "Status is required");
        return factory.fromTransaction(session -> {
            List<Exchange> exchanges = exchangeDao.findByStatus(session, status);
            for (Exchange e : exchanges) {
                initializeExchange(e);
            }
            return exchanges;
        });
    }

    private LocalDateTime deadline(Session session, Exchange exchange) {
        Optional<Meetup> meetup = meetupDao.findAccepted(session, exchange.getExchangeId());
        if (meetup.isPresent()) {
            return meetup.get().getMeetTime().plusHours(24);
        }
        try {
            return LocalDateTime.parse(json.readTree(exchange.getTradeSnapshot()).get("acceptedAtUtc").asText()).plusHours(24);
        } catch (JsonProcessingException | RuntimeException e) {
            throw new IllegalStateException("Exchange " + exchange.getExchangeId() + " has an unreadable snapshot", e);
        }
    }

    private Map<Integer, Member> lockUsers(Session session, TradeProposal proposal) {
        Map<Integer, Member> users = new HashMap<>();
        for (int id : new TreeSet<>(List.of(proposal.getSeeker().getUserId(), proposal.getOriginalOwner().getUserId()))) {
            users.put(id, (Member) userDao.getByIdForUpdate(session, id));
        }
        return users;
    }

    private Map<Integer, Book> lockBooks(Session session, TradeProposal proposal) {
        TreeSet<Integer> ids = new TreeSet<>();
        ids.add(proposal.getRequestedBook().getBookId());
        for (Book b : proposal.getOfferedBooks()) {
            ids.add(b.getBookId());
        }
        Map<Integer, Book> books = new HashMap<>();
        for (int id : ids) {
            books.put(id, bookDao.getByIdForUpdate(session, id));
        }
        return books;
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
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
