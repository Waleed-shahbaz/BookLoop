package com.bookloop.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "UNIVERSITY", schema = "dbo")
public class University {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "university_id")
    private int universityId;

    @Nationalized
    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "email_domain", nullable = false, unique = true, length = 60)
    private String emailDomain;

    protected University() {
    }

    public University(String name, String emailDomain) {
        setName(name);
        setEmailDomain(emailDomain);
    }

    public int getUniversityId() {
        return universityId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = ModelValidation.text(name, "University name", 100);
    }

    public String getEmailDomain() {
        return emailDomain;
    }

    public void setEmailDomain(String emailDomain) {
        this.emailDomain = domain(emailDomain);
    }

    private static String domain(String value) {
        String domain = ModelValidation.normalized(value, "Email domain", 60);
        if (!domain.matches("[a-z0-9]+(?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9]+(?:[a-z0-9-]*[a-z0-9])?)+")) {
            throw new IllegalArgumentException("Expected an email domain such as campus.example");
        }
        return domain;
    }
}
