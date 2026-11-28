package com.bookloop.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.bookloop.model.ExchangeStatus;
import com.bookloop.model.University;
import org.hibernate.SessionFactory;

public final class ReportService {
    public record UniversityCount(String university, long exchanges) {
    }

    private final SessionFactory factory;
    private final AuthService auth;

    public ReportService(SessionFactory factory, AuthService auth) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
    }

    /** Exchanges per participating university; an exchange counts once per university. */
    public List<UniversityCount> exchangesPerUniversity(int adminId) {
        auth.requireAdministrator(adminId);
        return factory.fromTransaction(session -> {
            List<Object[]> rows = session.createSelectionQuery("""
                    select s.university.universityId, o.university.universityId
                    from Exchange e join e.proposal p join p.seeker s join p.originalOwner o
                    """, Object[].class).getResultList();
            Map<Integer, Long> counts = new HashMap<>();
            for (Object[] row : rows) {
                counts.merge((Integer) row[0], 1L, Long::sum);
                if (!row[0].equals(row[1])) {
                    counts.merge((Integer) row[1], 1L, Long::sum);
                }
            }
            List<UniversityCount> result = new ArrayList<>();
            for (University u : session.createSelectionQuery("from University u", University.class).getResultList()) {
                Long n = counts.get(u.getUniversityId());
                if (n != null) {
                    result.add(new UniversityCount(u.getName(), n));
                }
            }
            result.sort(Comparator.comparingLong(UniversityCount::exchanges).reversed()
                    .thenComparing(UniversityCount::university));
            return result;
        });
    }

    public double completionRate(int adminId) {
        auth.requireAdministrator(adminId);
        return factory.fromTransaction(session -> {
            long total = session.createSelectionQuery("select count(e) from Exchange e", Long.class).getSingleResult();
            long done = session.createSelectionQuery("select count(e) from Exchange e where e.status = :s", Long.class)
                    .setParameter("s", ExchangeStatus.COMPLETED).getSingleResult();
            return total == 0 ? 0.0 : (double) done / total;
        });
    }

    public long disputes(int adminId) {
        auth.requireAdministrator(adminId);
        return factory.fromTransaction(session -> session.createSelectionQuery(
                "select count(e) from Exchange e where e.status in (:statuses)", Long.class)
                .setParameter("statuses", List.of(ExchangeStatus.NO_SHOW, ExchangeStatus.FROZEN))
                .getSingleResult());
    }
}
