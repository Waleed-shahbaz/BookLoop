package com.bookloop.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import com.bookloop.dao.BookDAO;
import com.bookloop.dao.ExchangeDAO;
import com.bookloop.dao.ProposalDAO;
import com.bookloop.dao.UserDAO;
import com.bookloop.model.Administrator;
import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Exchange;
import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.Member;
import com.bookloop.model.ProposalStatus;
import com.bookloop.model.TradeProposal;
import com.bookloop.model.User;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;

public final class TradeService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final Clock clock;
    private final ProposalDAO proposalDao = new ProposalDAO();
    private final ExchangeDAO exchangeDao = new ExchangeDAO();
    private final BookDAO bookDao = new BookDAO();
    private final UserDAO userDao = new UserDAO();
    private final ObjectMapper json = new ObjectMapper();

    public TradeService(SessionFactory factory, AuthService auth, Clock clock) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
        this.clock = Objects.requireNonNull(clock);
    }

    public TradeProposal createProposal(int seekerId, int requestedBookId, List<Integer> offeredBookIds) {
        Objects.requireNonNull(offeredBookIds, "Offered books list is required");
        if (offeredBookIds.isEmpty()) {
            throw new IllegalArgumentException("At least one offered book is required");
        }
        Set<Integer> distinctOffered = new HashSet<>(offeredBookIds);
        if (distinctOffered.size() != offeredBookIds.size()) {
            throw new IllegalArgumentException("Offered books must be distinct");
        }
        if (distinctOffered.contains(requestedBookId)) {
            throw new IllegalArgumentException("Requested book cannot be included in offered books");
        }

        return factory.fromTransaction(session -> {
            Member seeker = auth.requireMember(session, seekerId, false);
            Book requestedBook = bookDao.getById(session, requestedBookId);

            if (requestedBook.isDeleted() || requestedBook.getStatus() != BookStatus.AVAILABLE) {
                throw new IllegalStateException("Requested book is not available for trade");
            }
            if (requestedBook.getOwner().getUserId() == seekerId) {
                throw new IllegalArgumentException("You cannot propose a trade for your own book");
            }

            int ownerUniversityId = requestedBook.getOwner().getUniversity().getUniversityId();
            if (!AuthService.isVisibleTo(seeker, requestedBook.getVisibility(), ownerUniversityId)) {
                throw new SecurityException("Requested book is not visible to you");
            }

            List<Book> offeredBooks = new ArrayList<>();
            for (int offeredId : offeredBookIds) {
                Book offeredBook = bookDao.getById(session, offeredId);
                if (offeredBook.getOwner().getUserId() != seekerId) {
                    throw new SecurityException("You can only offer books that you own");
                }
                if (offeredBook.isDeleted() || offeredBook.getStatus() != BookStatus.AVAILABLE) {
                    throw new IllegalStateException("Offered book " + offeredBook.getTitle() + " is not available");
                }
                offeredBooks.add(offeredBook);
            }

            LocalDateTime nowUtc = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            TradeProposal proposal = new TradeProposal(seeker, requestedBook, offeredBooks, nowUtc);
            proposalDao.insert(session, proposal);

            initializeProposal(proposal);
            return proposal;
        });
    }

    public TradeProposal getProposalById(int proposalId) {
        User current = auth.getCurrentUser();
        return factory.fromTransaction(session -> {
            TradeProposal proposal = proposalDao.getById(session, proposalId);
            requireParticipantOrAdmin(current, proposal);
            initializeProposal(proposal);
            return proposal;
        });
    }

    public List<Book> getOfferedBooks(int proposalId) {
        User current = auth.getCurrentUser();
        return factory.fromTransaction(session -> {
            TradeProposal proposal = proposalDao.getById(session, proposalId);
            requireParticipantOrAdmin(current, proposal);
            List<Book> books = proposalDao.findOfferedBooks(session, proposalId);
            for (Book b : books) {
                Hibernate.initialize(b.getOwner());
                Hibernate.initialize(b.getOwner().getUniversity());
            }
            return books;
        });
    }

    public List<TradeProposal> getProposalsByMember(int memberId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, memberId, false);
            List<TradeProposal> proposals = proposalDao.findByMember(session, memberId);
            for (TradeProposal p : proposals) {
                initializeProposal(p);
            }
            return proposals;
        });
    }

    public void declineProposal(int proposalId, int actorId) {
        factory.inTransaction(session -> {
            auth.requireMember(session, actorId, false);
            TradeProposal proposal = proposalDao.getByIdForUpdate(session, proposalId);

            if (proposal.getStatus() != ProposalStatus.PENDING) {
                throw new IllegalStateException("Only pending proposals can be declined");
            }
            if (proposal.getOriginalOwner().getUserId() != actorId) {
                throw new SecurityException("Only the original book owner can decline this proposal");
            }

            proposal.setStatus(ProposalStatus.DECLINED);
        });
    }

    public Exchange acceptProposal(int proposalId, int actorId) {
        return factory.fromTransaction(session -> {
            auth.requireMember(session, actorId, false);
            TradeProposal proposal = proposalDao.getById(session, proposalId);
            if (proposal.getOriginalOwner().getUserId() != actorId) {
                throw new SecurityException("Only the original book owner can accept this proposal");
            }

            int seekerId = proposal.getSeeker().getUserId();
            int ownerId = actorId;

            // Lock order is users (ascending ID), then proposal, then books (ascending ID). Taking the proposal
            // lock first deadlocks with a competing acceptance that declines this proposal while holding the owner.
            int firstUserId = Math.min(seekerId, ownerId);
            int secondUserId = Math.max(seekerId, ownerId);
            Member firstUser = (Member) userDao.getByIdForUpdate(session, firstUserId);
            Member secondUser = (Member) userDao.getByIdForUpdate(session, secondUserId);
            Member seeker = (seekerId == firstUserId) ? firstUser : secondUser;
            Member owner = (ownerId == firstUserId) ? firstUser : secondUser;
            // Rows loaded before the lock was granted may be stale after waiting on a competing commit
            session.refresh(firstUser);
            session.refresh(secondUser);

            proposalDao.getByIdForUpdate(session, proposalId);
            session.refresh(proposal);
            if (proposal.getStatus() != ProposalStatus.PENDING) {
                throw new IllegalStateException("Only pending proposals can be accepted");
            }

            if (!seeker.isVerified() || seeker.isSuspended()) {
                throw new IllegalStateException("Seeker account is not eligible for trading");
            }
            if (!owner.isVerified() || owner.isSuspended()) {
                throw new IllegalStateException("Owner account is not eligible for trading");
            }

            // Lock all involved books deterministically by ascending book ID
            Set<Integer> bookIds = new TreeSet<>();
            bookIds.add(proposal.getRequestedBook().getBookId());
            for (Book b : proposal.getOfferedBooks()) {
                bookIds.add(b.getBookId());
            }

            Map<Integer, Book> lockedBooks = new HashMap<>();
            for (int bId : bookIds) {
                Book locked = bookDao.getByIdForUpdate(session, bId);
                session.refresh(locked);
                lockedBooks.put(bId, locked);
            }

            Book requestedBook = lockedBooks.get(proposal.getRequestedBook().getBookId());
            if (requestedBook.isDeleted() || requestedBook.getStatus() != BookStatus.AVAILABLE) {
                throw new IllegalStateException("Requested book is no longer available");
            }
            if (requestedBook.getOwner().getUserId() != ownerId) {
                throw new IllegalStateException("Requested book is no longer owned by the original owner");
            }
            if (!AuthService.isVisibleTo(seeker, requestedBook.getVisibility(), owner.getUniversity().getUniversityId())) {
                throw new SecurityException("Requested book is not visible to the seeker");
            }

            List<Book> offeredBooks = new ArrayList<>();
            for (Book b : proposal.getOfferedBooks()) {
                Book locked = lockedBooks.get(b.getBookId());
                if (locked.isDeleted() || locked.getStatus() != BookStatus.AVAILABLE) {
                    throw new IllegalStateException("Offered book " + locked.getTitle() + " is no longer available");
                }
                if (locked.getOwner().getUserId() != seekerId) {
                    throw new IllegalStateException("Offered book " + locked.getTitle() + " is no longer owned by seeker");
                }
                offeredBooks.add(locked);
            }

            // Calculate signed settlement: requested points minus total offered points
            int requestedValue = requestedBook.getPointValue();
            int offeredValueSum = offeredBooks.stream().mapToInt(Book::getPointValue).sum();
            int settlement = requestedValue - offeredValueSum;

            // Validate spendable balance
            if (settlement > 0) {
                int spendable = calculateSpendableBalance(session, seeker);
                if (spendable < settlement) {
                    throw new IllegalStateException("Seeker has insufficient spendable points (" + spendable + " available, " + settlement + " required)");
                }
            } else if (settlement < 0) {
                int needed = -settlement;
                int spendable = calculateSpendableBalance(session, owner);
                if (spendable < needed) {
                    throw new IllegalStateException("Owner has insufficient spendable points (" + spendable + " available, " + needed + " required)");
                }
            }

            // Settle points
            seeker.setPoints(seeker.getPoints() - settlement);
            owner.setPoints(owner.getPoints() + settlement);

            // Reserve all books
            requestedBook.setStatus(BookStatus.RESERVED);
            for (Book b : offeredBooks) {
                b.setStatus(BookStatus.RESERVED);
            }

            // Mark proposal accepted
            proposal.setStatus(ProposalStatus.ACCEPTED);

            // Decline competing proposals involving any of the now-reserved books
            declineCompetingProposals(session, proposalId, bookIds);

            // Generate JSON snapshot
            LocalDateTime nowUtc = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            String snapshotJson = buildTradeSnapshot(proposalId, nowUtc, seeker, owner, requestedBook, offeredBooks, settlement);

            Exchange exchange = new Exchange(proposal, settlement, snapshotJson);
            exchangeDao.insert(session, exchange);

            initializeExchange(exchange);
            return exchange;
        });
    }

    public int getSpendableBalance(int memberId) {
        User current = auth.getCurrentUser();
        if (current.getUserId() != memberId && !(current instanceof Administrator)) {
            throw new SecurityException("This action is limited to the signed-in account");
        }
        return factory.fromTransaction(session -> {
            Member member = (Member) userDao.getById(session, memberId);
            return calculateSpendableBalance(session, member);
        });
    }

    /** Private-data read guard: original proposal participants or an administrator. */
    static void requireParticipantOrAdmin(User current, TradeProposal proposal) {
        if (current instanceof Administrator) {
            return;
        }
        int id = current.getUserId();
        if (id != proposal.getSeeker().getUserId() && id != proposal.getOriginalOwner().getUserId()) {
            throw new SecurityException("You are not a participant in this trade");
        }
    }

    int calculateSpendableBalance(Session session, Member member) {
        int stored = member.getPoints();
        List<ExchangeStatus> unresolved = List.of(ExchangeStatus.ACTIVE, ExchangeStatus.NO_SHOW, ExchangeStatus.FROZEN);
        List<Exchange> exchanges = session.createSelectionQuery("""
                from Exchange e join fetch e.proposal p
                where e.status in (:statuses)
                and (p.originalOwner.userId = :userId or p.seeker.userId = :userId)
                """, Exchange.class)
                .setParameter("statuses", unresolved)
                .setParameter("userId", member.getUserId())
                .getResultList();

        int lockedIncoming = 0;
        for (Exchange e : exchanges) {
            int amount = e.getSettlementAmount();
            int originalOwnerId = e.getProposal().getOriginalOwner().getUserId();
            int seekerId = e.getProposal().getSeeker().getUserId();

            if (member.getUserId() == originalOwnerId && amount > 0) {
                lockedIncoming += amount;
            } else if (member.getUserId() == seekerId && amount < 0) {
                lockedIncoming += (-amount);
            }
        }

        return Math.max(0, stored - lockedIncoming);
    }

    private void declineCompetingProposals(Session session, int currentProposalId, Set<Integer> bookIds) {
        List<TradeProposal> competing = session.createSelectionQuery("""
                from TradeProposal p where p.status = :pending and p.proposalId != :currId
                and (p.requestedBook.bookId in (:bookIds) or exists (select 1 from p.offeredBooks ob where ob.bookId in (:bookIds)))
                """, TradeProposal.class)
                .setParameter("pending", ProposalStatus.PENDING)
                .setParameter("currId", currentProposalId)
                .setParameter("bookIds", bookIds)
                .getResultList();

        for (TradeProposal cp : competing) {
            cp.setStatus(ProposalStatus.DECLINED);
        }
    }

    private String buildTradeSnapshot(int proposalId, LocalDateTime nowUtc, Member seeker, Member owner,
                                      Book requestedBook, List<Book> offeredBooks, int settlement) {
        ObjectNode root = json.createObjectNode();
        root.put("proposalId", proposalId);
        root.put("acceptedAtUtc", nowUtc.toString());
        root.put("settlementAmount", settlement);

        ObjectNode seekerNode = root.putObject("seeker");
        seekerNode.put("userId", seeker.getUserId());
        seekerNode.put("name", seeker.getName());

        ObjectNode ownerNode = root.putObject("originalOwner");
        ownerNode.put("userId", owner.getUserId());
        ownerNode.put("name", owner.getName());

        ObjectNode reqNode = root.putObject("requestedBook");
        reqNode.put("bookId", requestedBook.getBookId());
        reqNode.put("title", requestedBook.getTitle());
        reqNode.put("pointValue", requestedBook.getPointValue());

        ArrayNode offArray = root.putArray("offeredBooks");
        for (Book b : offeredBooks) {
            ObjectNode bNode = offArray.addObject();
            bNode.put("bookId", b.getBookId());
            bNode.put("title", b.getTitle());
            bNode.put("pointValue", b.getPointValue());
        }

        try {
            return json.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize trade snapshot JSON", e);
        }
    }

    private static void initializeProposal(TradeProposal proposal) {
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

    private static void initializeExchange(Exchange exchange) {
        Hibernate.initialize(exchange.getProposal());
        initializeProposal(exchange.getProposal());
    }
}
