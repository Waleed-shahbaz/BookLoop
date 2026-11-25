package com.bookloop.dao;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.bookloop.model.University;
import org.hibernate.LockMode;
import org.hibernate.Session;

public class UniversityDAO {
    public void insert(Session session, University entity) {
        session.persist(entity);
    }

    public University getById(Session session, int id) {
        return DaoLookup.require(session, University.class, id, LockMode.NONE);
    }

    public Optional<University> findByDomain(Session session, String domain) {
        return session.createSelectionQuery("from University u where u.emailDomain = :domain", University.class)
                .setParameter("domain", domain.strip().toLowerCase(Locale.ROOT))
                .uniqueResultOptional();
    }

    public List<University> findAll(Session session) {
        return session.createSelectionQuery("from University u order by u.name, u.universityId", University.class)
                .getResultList();
    }

    public void remove(Session session, int id) {
        session.remove(getById(session, id));
    }
}
