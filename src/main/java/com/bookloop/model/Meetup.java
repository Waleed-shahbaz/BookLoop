package com.bookloop.model;

import java.time.LocalDateTime;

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
@Table(name = "MEETUP", schema = "dbo")
public class Meetup {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "meetup_id")
    private int meetupId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exchange_id", nullable = false, updatable = false)
    private Exchange exchange;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proposer_id", nullable = false, updatable = false)
    private Member proposer;

    @Nationalized
    @Column(name = "location", nullable = false, updatable = false, length = 150)
    private String location;

    @Column(name = "meet_time", nullable = false, updatable = false, secondPrecision = 7)
    private LocalDateTime meetTime;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private MeetupStatus status = MeetupStatus.PENDING;

    protected Meetup() {
    }

    public Meetup(Exchange exchange, Member proposer, String location, LocalDateTime meetTime) {
        this.exchange = ModelValidation.required(exchange, "exchange");
        this.proposer = ModelValidation.required(proposer, "proposer");
        this.location = ModelValidation.text(location, "location", 150);
        this.meetTime = ModelValidation.required(meetTime, "meet time");
    }

    public int getMeetupId() {
        return meetupId;
    }

    public Exchange getExchange() {
        return exchange;
    }

    public Member getProposer() {
        return proposer;
    }

    public String getLocation() {
        return location;
    }

    public LocalDateTime getMeetTime() {
        return meetTime;
    }

    public MeetupStatus getStatus() {
        return status;
    }

    public void setStatus(MeetupStatus status) {
        this.status = ModelValidation.required(status, "status");
    }
}
