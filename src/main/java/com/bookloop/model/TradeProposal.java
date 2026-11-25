package com.bookloop.model;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "TRADE_PROPOSAL", schema = "dbo")
public class TradeProposal {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "proposal_id")
    private int proposalId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seeker_id", nullable = false, updatable = false)
    private Member seeker;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false, updatable = false)
    private Member originalOwner;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_book_id", nullable = false, updatable = false)
    private Book requestedBook;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "PROPOSAL_BOOK", schema = "dbo",
            joinColumns = @JoinColumn(name = "proposal_id"),
            inverseJoinColumns = @JoinColumn(name = "book_id"))
    private Set<Book> offeredBooks = new LinkedHashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 8)
    private ProposalStatus status = ProposalStatus.PENDING;

    @Column(name = "created_at", nullable = false, updatable = false, secondPrecision = 7)
    private LocalDateTime createdAt;

    protected TradeProposal() {
    }

    public TradeProposal(Member seeker, Book requestedBook, Collection<Book> offeredBooks,
                         LocalDateTime createdAtUtc) {
        this.seeker = ModelValidation.required(seeker, "Seeker");
        this.requestedBook = ModelValidation.required(requestedBook, "Requested book");
        this.originalOwner = requestedBook.getOwner();
        this.createdAt = ModelValidation.required(createdAtUtc, "Creation time");
        Set<Integer> savedBookIds = new HashSet<>();
        for (Book offeredBook : ModelValidation.required(offeredBooks, "Offered books")) {
            Book book = ModelValidation.required(offeredBook, "Offered book");
            int bookId = book.getBookId();
            if (!this.offeredBooks.add(book) || (bookId != 0 && !savedBookIds.add(bookId))) {
                throw new IllegalArgumentException("Offered books must be distinct");
            }
        }
        if (this.offeredBooks.isEmpty()) {
            throw new IllegalArgumentException("At least one offered book is required");
        }
    }

    public int getProposalId() {
        return proposalId;
    }

    public Member getSeeker() {
        return seeker;
    }

    public Member getOriginalOwner() {
        return originalOwner;
    }

    public Book getRequestedBook() {
        return requestedBook;
    }

    public Set<Book> getOfferedBooks() {
        return Collections.unmodifiableSet(offeredBooks);
    }

    public ProposalStatus getStatus() {
        return status;
    }

    public void setStatus(ProposalStatus status) {
        this.status = ModelValidation.required(status, "Proposal status");
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
