package com.bookloop.model;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;

@Entity
@DiscriminatorValue("ADMIN")
public class Administrator extends User {
    protected Administrator() {
    }

    public Administrator(String name, String email, String passwordHash) {
        super(name, email, passwordHash);
        setVerified(true);
    }

    @Override
    public UserRole getRole() {
        return UserRole.ADMIN;
    }
}
