package com.bookloop.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DomainModelTest {
    private static final String HASH = BCrypt.hashpw("temporary-model-test-password", BCrypt.gensalt(4));
    private static final LocalDateTime NOW_UTC = LocalDateTime.of(2026, 11, 24, 13, 0);

    @Test
    void memberDefaultsAndBoundsMatchSharedContract() {
        University university = new University(" Campus ", " CAMPUS.EXAMPLE ");
        Member member = new Member("Reader", " READER@CAMPUS.EXAMPLE ", HASH, university);

        assertEquals("campus.example", university.getEmailDomain());
        assertEquals("reader@campus.example", member.getEmail());
        assertEquals(UserRole.MEMBER, member.getRole());
        assertFalse(member.isVerified());
        assertEquals(0, member.getPoints());
        assertEquals(new BigDecimal("3.00"), member.getTrustRating());

        assertThrows(IllegalArgumentException.class, () -> member.setPoints(-1));
        assertThrows(IllegalArgumentException.class, () -> member.setTrustRating(new BigDecimal("5.01")));
        assertThrows(IllegalArgumentException.class, () -> member.setTrustRating(new BigDecimal("3.005")));
        member.setTrustRating(new BigDecimal("5"));
        assertEquals(new BigDecimal("5.00"), member.getTrustRating());
        assertThrows(IllegalArgumentException.class, () -> member.setPasswordHash("plaintext"));
        assertThrows(IllegalArgumentException.class, () -> new University("Campus", "@campus.example"));
    }

    @Test
    void listingPointBoundsAndHistoricalOwnerAreIndependentOfLaterBookOwnership() {
        University university = new University("Campus", "campus.example");
        Member owner = new Member("Owner", "owner@campus.example", HASH, university);
        Member seeker = new Member("Seeker", "seeker@campus.example", HASH, university);
        Book requested = book(owner, 60);
        Book offered = book(seeker, 85);

        assertThrows(IllegalArgumentException.class, () -> requested.setPointValue(0));
        assertThrows(IllegalArgumentException.class, () -> requested.setPointValue(101));
        assertThrows(IllegalArgumentException.class, () -> new TradeProposal(seeker, requested, List.of(), NOW_UTC));
        assertThrows(IllegalArgumentException.class,
                () -> new TradeProposal(seeker, requested, List.of(offered, offered), NOW_UTC));

        TradeProposal proposal = new TradeProposal(seeker, requested, List.of(offered), NOW_UTC);
        Exchange exchange = new Exchange(proposal, -25, "{\"settlementAmount\":-25}");
        requested.setOwner(seeker);

        assertSame(owner, proposal.getOriginalOwner());
        assertSame(seeker, proposal.getRequestedBook().getOwner());
        assertEquals(1, proposal.getOfferedBooks().size());
        assertThrows(UnsupportedOperationException.class, () -> proposal.getOfferedBooks().clear());
        assertEquals(-25, exchange.getSettlementAmount());
        assertEquals(ExchangeStatus.ACTIVE, exchange.getStatus());
    }

    private static Book book(Member owner, int points) {
        return new Book(owner, "Algorithms", "A. Author", "Computing", Condition.GOOD, points, Visibility.LOBBY);
    }
}
