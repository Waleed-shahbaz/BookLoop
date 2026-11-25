package com.bookloop.dao;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.bookloop.model.Condition;
import com.bookloop.model.Member;
import com.bookloop.model.University;
import com.bookloop.model.Visibility;
import com.bookloop.service.AuthService;
import com.bookloop.service.BookService;
import com.bookloop.service.BookService.SearchFilters;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import static org.junit.jupiter.api.Assertions.*;

class SqlServerMarketplacePerformanceIT {
    @Test
    void measuresScopedSearchWithTenThousandIsolatedRows() throws Exception {
        try (var factory = SqlServerTestDatabase.open()) {
            String account = "perf-" + UUID.randomUUID().toString().replace("-", "");
            String domain = account + ".example";
            String password = UUID.randomUUID().toString();
            String hash = BCrypt.hashpw(password, BCrypt.gensalt(4));
            int[] fixture = factory.fromTransaction(session -> {
                University campus = new University("Performance campus", domain);
                new UniversityDAO().insert(session, campus);
                Member owner = new Member("Performance member", "reader@" + domain, hash, campus);
                owner.setVerified(true);
                owner.setCity("Lahore");
                owner.setArea("Gulberg");
                new UserDAO().insert(session, owner);
                return new int[]{campus.getUniversityId(), owner.getUserId()};
            });
            try {
                factory.inTransaction(session -> {
                    int inserted = session.createNativeMutationQuery("""
                            WITH Digits AS (SELECT n FROM (VALUES (0),(1),(2),(3),(4),(5),(6),(7),(8),(9)) d(n)),
                            Numbers AS (SELECT a.n + 10*b.n + 100*c.n + 1000*d.n AS n
                                     FROM Digits a CROSS JOIN Digits b CROSS JOIN Digits c CROSS JOIN Digits d)
                            INSERT dbo.BOOK (owner_id,title,author,category,book_condition,point_value,visibility,status,is_deleted)
                            SELECT :owner, CONCAT(:prefix, N' ', n), N'Test Author', N'Computing',
                                   'GOOD', (n % 100) + 1,
                                   CASE WHEN n < 5000 THEN 'LOBBY' ELSE 'PUBLIC' END, 'AVAILABLE', 0
                            FROM Numbers
                            """).setParameter("owner", fixture[1]).setParameter("prefix", account).executeUpdate();
                    assertEquals(10_000, inserted);
                });
                AuthService auth = new AuthService(factory, (address, code) -> {
                    throw new AssertionError("The performance test does not send mail");
                }, Clock.systemUTC());
                auth.login("reader@" + domain, password);
                BookService service = new BookService(factory, auth, book -> {
                    throw new AssertionError("Search does not call Ollama");
                }, Clock.systemUTC());
                var filters = new SearchFilters(account, "Lahore", "Gulberg", Condition.GOOD, "Computing", 40, 80);
                StringBuilder daoTimes = new StringBuilder();
                StringBuilder serviceTimes = new StringBuilder();
                for (int run = 0; run < 5; run++) {
                    Visibility scope = run % 2 == 0 ? Visibility.LOBBY : Visibility.PUBLIC;
                    factory.inTransaction(session -> {
                        long start = System.nanoTime();
                        var rows = new BookDAO().search(session, scope, fixture[0], account, "Lahore", "Gulberg",
                                Condition.GOOD, "Computing", 40, 80, BookService.SEARCH_LIMIT);
                        daoTimes.append(elapsedMillis(start)).append(' ');
                        assertEquals(BookService.SEARCH_LIMIT, rows.size());
                        assertTrue(rows.stream().allMatch(book -> book.getVisibility() == scope));
                    });
                    long start = System.nanoTime();
                    var rows = service.search(fixture[1], scope, filters);
                    serviceTimes.append(elapsedMillis(start)).append(' ');
                    assertEquals(BookService.SEARCH_LIMIT, rows.size());
                    assertTrue(rows.stream().allMatch(book -> book.getVisibility() == scope));
                }
                System.out.println("10,000 rows | DAO query/hydration ms: " + daoTimes + "| service with authorization and transaction ms: " + serviceTimes);
            } finally {
                factory.inTransaction(session -> {
                    session.createMutationQuery("delete from Book b where b.owner.userId = :owner")
                            .setParameter("owner", fixture[1]).executeUpdate();
                    session.remove(new UserDAO().getById(session, fixture[1]));
                    session.flush();
                    new UniversityDAO().remove(session, fixture[0]);
                });
            }
        }
    }

    private static long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
