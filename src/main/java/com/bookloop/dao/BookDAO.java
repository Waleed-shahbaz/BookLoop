package com.bookloop.dao;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.bookloop.model.Book;
import com.bookloop.model.BookStatus;
import com.bookloop.model.Condition;
import com.bookloop.model.Visibility;
import org.hibernate.LockMode;
import org.hibernate.Session;
import org.hibernate.query.SelectionQuery;

public class BookDAO {
    public void insert(Session session, Book book) {
        session.persist(book);
    }

    public Book getById(Session session, int id) {
        return DaoLookup.require(session, Book.class, id, LockMode.NONE);
    }

    public Book getByIdForUpdate(Session session, int id) {
        return DaoLookup.require(session, Book.class, id, LockMode.PESSIMISTIC_WRITE);
    }

    public List<Book> findAvailableByOwner(Session session, int ownerId) {
        return session.createSelectionQuery("""
                from Book b where b.owner.userId = :ownerId and b.deleted = false and b.status = :status
                order by b.title, b.bookId
                """, Book.class)
                .setParameter("ownerId", ownerId)
                .setParameter("status", BookStatus.AVAILABLE)
                .getResultList();
    }

    public List<Book> findOwned(Session session, int ownerId) {
        return session.createSelectionQuery("""
                select b from Book b join fetch b.owner owner left join fetch owner.university
                where owner.userId = :ownerId and b.deleted = false order by b.title, b.bookId
                """, Book.class).setParameter("ownerId", ownerId).getResultList();
    }

    public List<Book> findVisibleAvailableByOwner(Session session, int ownerId, int actorId, int universityId) {
        return session.createSelectionQuery("""
                select b from Book b join fetch b.owner owner left join fetch owner.university
                where owner.userId = :ownerId and b.deleted = false and b.status = :available
                and (owner.userId = :actorId or b.visibility = :publicScope
                     or (b.visibility = :lobby and owner.university.universityId = :universityId))
                order by b.title, b.bookId
                """, Book.class).setParameter("ownerId", ownerId).setParameter("actorId", actorId)
                .setParameter("available", BookStatus.AVAILABLE).setParameter("publicScope", Visibility.PUBLIC)
                .setParameter("lobby", Visibility.LOBBY).setParameter("universityId", universityId).getResultList();
    }

    /** The service must authorize the requested scope before invoking this query. */
    public List<Book> search(Session session, Visibility scope, Integer universityId, String keyword,
                             String city, String area, Condition condition, String category,
                             Integer minPoints, Integer maxPoints) {
        return search(session, scope, universityId, keyword, city, area, condition, category,
                minPoints, maxPoints, Integer.MAX_VALUE);
    }

    public List<Book> search(Session session, Visibility scope, Integer universityId, String keyword,
                             String city, String area, Condition condition, String category,
                             Integer minPoints, Integer maxPoints, int limit) {
        if (scope == null) {
            throw new IllegalArgumentException("A marketplace scope is required");
        }
        if (scope == Visibility.LOBBY && (universityId == null || universityId < 1)) {
            throw new IllegalArgumentException("A lobby search requires a university ID");
        }
        if (minPoints != null && maxPoints != null && minPoints > maxPoints) {
            throw new IllegalArgumentException("Minimum points cannot exceed maximum points");
        }

        StringBuilder hql = new StringBuilder("""
                select b from Book b join fetch b.owner owner
                left join fetch owner.university
                where b.deleted = false and b.visibility = :scope
                """);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("scope", scope);
        if (scope == Visibility.LOBBY) {
            addFilter(hql, parameters, "owner.university.universityId = :universityId", "universityId", universityId);
        }
        if (keyword != null && !keyword.isBlank()) {
            String pattern = "%" + keyword.strip().toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_").replace("[", "![") + "%";
            addFilter(hql, parameters, """
                    (lower(b.title) like :keyword escape '!' or lower(b.author) like :keyword escape '!')
                    """, "keyword", pattern);
        }
        addFilter(hql, parameters, "owner.city = :city", "city", nonBlank(city));
        addFilter(hql, parameters, "owner.area = :area", "area", nonBlank(area));
        addFilter(hql, parameters, "b.condition = :condition", "condition", condition);
        addFilter(hql, parameters, "b.category = :category", "category", nonBlank(category));
        addFilter(hql, parameters, "b.pointValue >= :minPoints", "minPoints", minPoints);
        addFilter(hql, parameters, "b.pointValue <= :maxPoints", "maxPoints", maxPoints);

        hql.append(" order by b.title, b.bookId");
        SelectionQuery<Book> query = session.createSelectionQuery(hql.toString(), Book.class);
        parameters.forEach(query::setParameter);
        return query.setMaxResults(limit).getResultList();
    }

    private static void addFilter(StringBuilder hql, Map<String, Object> parameters,
                                  String predicate, String name, Object value) {
        if (value != null) {
            hql.append(" and ").append(predicate);
            parameters.put(name, value);
        }
    }

    private static String nonBlank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
