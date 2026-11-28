package com.bookloop.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.bookloop.dao.ExchangeDAO;
import com.bookloop.dao.MeetupDAO;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.Meetup;
import com.bookloop.model.MeetupStatus;
import com.bookloop.model.Member;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.User;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;

public final class MeetupService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final Clock clock;
    private final MeetupDAO meetupDao = new MeetupDAO();
    private final ExchangeDAO exchangeDao = new ExchangeDAO();

    public MeetupService(SessionFactory factory, AuthService auth, Clock clock) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
        this.clock = Objects.requireNonNull(clock);
    }

    public Meetup proposeMeetup(int exchangeId, int actorId, String location, LocalDateTime meetTimeUtc) {
        validateInput(location, meetTimeUtc);

        return factory.fromTransaction(session -> {
            Member actor = auth.requireMember(session, actorId, false);
            Exchange exchange = exchangeDao.getByIdForUpdate(session, exchangeId);
            return propose(session, exchange, actor, location, meetTimeUtc);
        });
    }

    private static void validateInput(String location, LocalDateTime meetTimeUtc) {
        Objects.requireNonNull(location, "Location is required");
        if (location.strip().isEmpty() || location.strip().length() > 150) {
            throw new IllegalArgumentException("Location must be non-blank and at most 150 characters");
        }
        Objects.requireNonNull(meetTimeUtc, "Meetup time is required");
    }

    /** Shared by propose and counter; the caller holds the exchange row lock inside its transaction. */
    private Meetup propose(Session session, Exchange exchange, Member actor, String location, LocalDateTime meetTimeUtc) {
        if (exchange.getStatus() != ExchangeStatus.ACTIVE) {
            throw new IllegalStateException("Meetups can only be proposed for active exchanges");
        }
        if (exchange.isOwnerConfirmed() || exchange.isSeekerConfirmed()) {
            throw new IllegalStateException("Cannot reschedule or propose meetup after handover confirmation");
        }

        TradeProposal proposal = exchange.getProposal();
        int actorId = actor.getUserId();
        if (actorId != proposal.getSeeker().getUserId() && actorId != proposal.getOriginalOwner().getUserId()) {
            throw new SecurityException("Only exchange participants can propose a meetup");
        }

        LocalDateTime nowUtc = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (!meetTimeUtc.isAfter(nowUtc)) {
            throw new IllegalArgumentException("Meetup time must be in the future");
        }

        // Supersede any pending meetup proposals for this exchange
        for (Meetup m : meetupDao.findByExchange(session, exchange.getExchangeId())) {
            if (m.getStatus() == MeetupStatus.PENDING) {
                m.setStatus(MeetupStatus.SUPERSEDED);
            }
        }
        session.flush();

        Meetup meetup = new Meetup(exchange, actor, location.strip(), meetTimeUtc);
        meetupDao.insert(session, meetup);

        initializeMeetup(meetup);
        return meetup;
    }

    public Meetup respondToMeetup(int meetupId, int actorId, MeetupStatus response) {
        if (response != MeetupStatus.ACCEPTED && response != MeetupStatus.DECLINED) {
            throw new IllegalArgumentException("Response must be ACCEPTED or DECLINED");
        }

        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            Meetup meetup = lockedMeetup(session, meetupId);
            Exchange exchange = meetup.getExchange();

            if (exchange.getStatus() != ExchangeStatus.ACTIVE) {
                throw new IllegalStateException("Cannot respond to meetup for an inactive exchange");
            }
            if (exchange.isOwnerConfirmed() || exchange.isSeekerConfirmed()) {
                throw new IllegalStateException("Cannot respond to meetup after handover confirmation");
            }
            if (meetup.getStatus() != MeetupStatus.PENDING) {
                throw new IllegalStateException("Can only respond to pending meetups");
            }

            TradeProposal proposal = exchange.getProposal();
            int seekerId = proposal.getSeeker().getUserId();
            int ownerId = proposal.getOriginalOwner().getUserId();

            if (actorId != seekerId && actorId != ownerId) {
                throw new SecurityException("Only exchange participants can respond to a meetup");
            }
            if (meetup.getProposer().getUserId() == actorId) {
                throw new SecurityException("You cannot respond to your own meetup proposal");
            }

            if (response == MeetupStatus.ACCEPTED) {
                // If an accepted meetup already exists, supersede it and flush before setting the new one to ACCEPTED
                Optional<Meetup> prevAccepted = meetupDao.findAccepted(session, exchange.getExchangeId());
                if (prevAccepted.isPresent()) {
                    Meetup old = prevAccepted.get();
                    old.setStatus(MeetupStatus.SUPERSEDED);
                    session.flush();
                }
                meetup.setStatus(MeetupStatus.ACCEPTED);
            } else {
                meetup.setStatus(MeetupStatus.DECLINED);
            }

            initializeMeetup(meetup);
            return meetup;
        });
    }

    public Meetup counterPropose(int existingMeetupId, int actorId, String location, LocalDateTime meetTimeUtc) {
        validateInput(location, meetTimeUtc);

        return factory.fromTransaction(session -> {
            Member actor = auth.requireMember(session, actorId, false);
            Meetup existing = lockedMeetup(session, existingMeetupId);
            Exchange exchange = existing.getExchange();
            TradeProposal proposal = exchange.getProposal();

            if (actorId != proposal.getSeeker().getUserId() && actorId != proposal.getOriginalOwner().getUserId()) {
                throw new SecurityException("Only exchange participants can counter-propose a meetup");
            }
            if (existing.getStatus() != MeetupStatus.PENDING) {
                throw new IllegalStateException("Can only counter-propose for a pending meetup");
            }
            if (existing.getProposer().getUserId() == actorId) {
                throw new SecurityException("You cannot counter-propose your own suggestion");
            }

            // propose() validates ACTIVE/unconfirmed/future time and supersedes the pending meetup
            return propose(session, exchange, actor, location, meetTimeUtc);
        });
    }

    /** Locks the meetup's exchange row (serializes with handover confirmation), then reloads the meetup. */
    private Meetup lockedMeetup(Session session, int meetupId) {
        Meetup meetup = meetupDao.getById(session, meetupId);
        exchangeDao.getByIdForUpdate(session, meetup.getExchange().getExchangeId());
        session.refresh(meetup);
        return meetup;
    }

    public Optional<Meetup> getAcceptedMeetup(int exchangeId) {
        User current = auth.getCurrentUser();
        return factory.fromTransaction(session -> {
            requireReadAccess(session, current, exchangeId);
            Optional<Meetup> opt = meetupDao.findAccepted(session, exchangeId);
            opt.ifPresent(MeetupService::initializeMeetup);
            return opt;
        });
    }

    public List<Meetup> getMeetupsByExchange(int exchangeId) {
        User current = auth.getCurrentUser();
        return factory.fromTransaction(session -> {
            requireReadAccess(session, current, exchangeId);
            List<Meetup> meetups = meetupDao.findByExchange(session, exchangeId);
            for (Meetup m : meetups) {
                initializeMeetup(m);
            }
            return meetups;
        });
    }

    public Optional<LocalDateTime> getMeetupDeadline(int exchangeId) {
        return getAcceptedMeetup(exchangeId).map(m -> m.getMeetTime().plusHours(24));
    }

    private void requireReadAccess(Session session, User current, int exchangeId) {
        TradeService.requireParticipantOrAdmin(current, exchangeDao.getById(session, exchangeId).getProposal());
    }

    private static void initializeMeetup(Meetup meetup) {
        Hibernate.initialize(meetup.getProposer());
        Hibernate.initialize(meetup.getExchange());
        Hibernate.initialize(meetup.getExchange().getProposal());
        TradeProposal proposal = meetup.getExchange().getProposal();
        Hibernate.initialize(proposal.getSeeker());
        Hibernate.initialize(proposal.getOriginalOwner());
    }
}
