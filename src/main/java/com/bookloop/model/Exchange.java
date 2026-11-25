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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "EXCHANGE", schema = "dbo")
public class Exchange {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "exchange_id")
    private int exchangeId;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proposal_id", nullable = false, unique = true, updatable = false)
    private TradeProposal proposal;

    @Column(name = "owner_confirmed", nullable = false)
    private boolean ownerConfirmed;

    @Column(name = "seeker_confirmed", nullable = false)
    private boolean seekerConfirmed;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 9)
    private ExchangeStatus status = ExchangeStatus.ACTIVE;

    @Column(name = "completed_at", secondPrecision = 7)
    private LocalDateTime completedAt;

    @Column(name = "settlement_amount", nullable = false, updatable = false)
    private int settlementAmount;

    @Nationalized
    @Column(name = "trade_snapshot", nullable = false, updatable = false, columnDefinition = "nvarchar(max)")
    private String tradeSnapshot;

    protected Exchange() {
    }

    public Exchange(TradeProposal proposal, int settlementAmount, String tradeSnapshot) {
        this.proposal = ModelValidation.required(proposal, "proposal");
        this.settlementAmount = settlementAmount;
        this.tradeSnapshot = ModelValidation.text(tradeSnapshot, "trade snapshot", Integer.MAX_VALUE);
    }

    public int getExchangeId() {
        return exchangeId;
    }

    public TradeProposal getProposal() {
        return proposal;
    }

    public boolean isOwnerConfirmed() {
        return ownerConfirmed;
    }

    public void setOwnerConfirmed(boolean ownerConfirmed) {
        this.ownerConfirmed = ownerConfirmed;
    }

    public boolean isSeekerConfirmed() {
        return seekerConfirmed;
    }

    public void setSeekerConfirmed(boolean seekerConfirmed) {
        this.seekerConfirmed = seekerConfirmed;
    }

    public ExchangeStatus getStatus() {
        return status;
    }

    public void setStatus(ExchangeStatus status) {
        this.status = ModelValidation.required(status, "status");
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public int getSettlementAmount() {
        return settlementAmount;
    }

    public String getTradeSnapshot() {
        return tradeSnapshot;
    }
}
