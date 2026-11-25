package com.bookloop.model;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "MESSAGE", schema = "dbo")
public class Message {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "message_id")
    private int messageId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proposal_id", nullable = false, updatable = false)
    private TradeProposal proposal;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sender_id", nullable = false, updatable = false)
    private Member sender;

    @Nationalized
    @Column(name = "content", nullable = false, updatable = false, columnDefinition = "nvarchar(max)")
    private String content;

    @Column(name = "sent_at", nullable = false, updatable = false, secondPrecision = 7)
    private LocalDateTime sentAt;

    protected Message() {
    }

    public Message(TradeProposal proposal, Member sender, String content, LocalDateTime sentAt) {
        this.proposal = ModelValidation.required(proposal, "proposal");
        this.sender = ModelValidation.required(sender, "sender");
        this.content = ModelValidation.text(content, "content", Integer.MAX_VALUE);
        this.sentAt = ModelValidation.required(sentAt, "sent at");
    }

    public int getMessageId() {
        return messageId;
    }

    public TradeProposal getProposal() {
        return proposal;
    }

    public Member getSender() {
        return sender;
    }

    public String getContent() {
        return content;
    }

    public LocalDateTime getSentAt() {
        return sentAt;
    }
}
