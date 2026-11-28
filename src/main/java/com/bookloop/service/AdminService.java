package com.bookloop.service;

import java.util.List;
import java.util.Objects;

import com.bookloop.dao.UniversityDAO;
import com.bookloop.dao.UserDAO;
import com.bookloop.model.Member;
import com.bookloop.model.University;
import com.bookloop.model.User;
import org.hibernate.SessionFactory;

public final class AdminService {
    private final SessionFactory factory;
    private final AuthService auth;
    private final UniversityDAO universities = new UniversityDAO();
    private final UserDAO users = new UserDAO();

    public AdminService(SessionFactory factory, AuthService auth) {
        this.factory = Objects.requireNonNull(factory);
        this.auth = Objects.requireNonNull(auth);
    }

    public void setSuspended(int adminId, int memberId, boolean suspended) {
        auth.requireAdministrator(adminId);
        factory.inTransaction(session -> {
            User user = users.getByIdForUpdate(session, memberId);
            if (!(user instanceof Member)) {
                throw new IllegalArgumentException("Only member accounts can be suspended");
            }
            user.setSuspended(suspended);
        });
    }

    public List<Member> getMembers(int adminId) {
        auth.requireAdministrator(adminId);
        return factory.fromTransaction(session -> session.createSelectionQuery(
                "select m from Member m join fetch m.university order by m.name, m.userId", Member.class)
                .getResultList());
    }

    public List<University> getUniversities(int adminId) {
        auth.requireAdministrator(adminId);
        return factory.fromTransaction(universities::findAll);
    }

    public University addUniversity(int adminId, String name, String emailDomain) {
        auth.requireAdministrator(adminId);
        University university = new University(name, emailDomain);
        return factory.fromTransaction(session -> {
            if (universities.findByDomain(session, university.getEmailDomain()).isPresent()) {
                throw new IllegalArgumentException("That email domain is already registered");
            }
            universities.insert(session, university);
            return university;
        });
    }

    public void removeUniversity(int adminId, int universityId) {
        auth.requireAdministrator(adminId);
        factory.inTransaction(session -> {
            universities.getById(session, universityId);
            long referencing = session.createSelectionQuery(
                    "select count(m) from Member m where m.university.universityId = :id", Long.class)
                    .setParameter("id", universityId).getSingleResult();
            if (referencing > 0) {
                throw new IllegalStateException("Universities with registered members cannot be removed");
            }
            universities.remove(session, universityId);
        });
    }
}
