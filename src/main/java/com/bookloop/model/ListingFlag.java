package com.bookloop.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "LISTING_FLAG", schema = "dbo")
public class ListingFlag {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "flag_id")
    private int flagId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "book_id", nullable = false, updatable = false)
    private Book book;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reporter_id", nullable = false, updatable = false)
    private Member reporter;

    @Nationalized
    @Column(name = "reason", nullable = false, updatable = false, length = 255)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 9)
    private FlagStatus status = FlagStatus.PENDING;

    @Nationalized
    @Column(name = "resolution", length = 255)
    private String resolution;

    protected ListingFlag() {
    }

    public ListingFlag(Book book, Member reporter, String reason) {
        this.book = ModelValidation.required(book, "book");
        this.reporter = ModelValidation.required(reporter, "reporter");
        this.reason = ModelValidation.text(reason, "reason", 255);
    }

    public int getFlagId() {
        return flagId;
    }

    public Book getBook() {
        return book;
    }

    public Member getReporter() {
        return reporter;
    }

    public String getReason() {
        return reason;
    }

    public FlagStatus getStatus() {
        return status;
    }

    public void setStatus(FlagStatus status) {
        this.status = ModelValidation.required(status, "status");
    }

    public String getResolution() {
        return resolution;
    }

    public void setResolution(String resolution) {
        this.resolution = ModelValidation.optionalText(resolution, "resolution", 255);
    }
}
