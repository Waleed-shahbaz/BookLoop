package com.bookloop.model;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "USERS", schema = "dbo")
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@DiscriminatorColumn(name = "role", discriminatorType = DiscriminatorType.STRING, length = 6)
public abstract class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private int userId;

    @Nationalized
    @Column(name = "name", nullable = false, length = 80)
    private String name;

    @Nationalized
    @Column(name = "email", nullable = false, unique = true, length = 100)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(name = "is_verified", nullable = false)
    private boolean verified;

    @Column(name = "is_suspended", nullable = false)
    private boolean suspended;

    @Column(name = "verification_code_hash", length = 255)
    private String verificationCodeHash;

    @Column(name = "verification_expiry", secondPrecision = 7)
    private LocalDateTime verificationExpiry;

    protected User() {
    }

    protected User(String name, String email, String passwordHash) {
        setName(name);
        setEmail(email);
        setPasswordHash(passwordHash);
    }

    public abstract UserRole getRole();

    public int getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = ModelValidation.text(name, "Name", 80);
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        String normalized = ModelValidation.normalized(email, "Email", 100);
        int separator = normalized.indexOf('@');
        if (normalized.length() > 100 || separator < 1 || separator != normalized.lastIndexOf('@')
                || separator == normalized.length() - 1 || normalized.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Email must contain a local part and domain");
        }
        this.email = normalized;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = ModelValidation.passwordHash(passwordHash);
    }

    public boolean isVerified() {
        return verified;
    }

    public void setVerified(boolean verified) {
        this.verified = verified;
    }

    public boolean isSuspended() {
        return suspended;
    }

    public void setSuspended(boolean suspended) {
        this.suspended = suspended;
    }

    public String getVerificationCodeHash() {
        return verificationCodeHash;
    }

    public LocalDateTime getVerificationExpiry() {
        return verificationExpiry;
    }

    public void setVerificationChallenge(String codeHash, LocalDateTime expiryUtc) {
        String validatedHash = ModelValidation.text(codeHash, "Verification code hash", 255);
        verificationExpiry = ModelValidation.required(expiryUtc, "Verification expiry");
        verificationCodeHash = validatedHash;
    }

    public void clearVerificationChallenge() {
        verificationCodeHash = null;
        verificationExpiry = null;
    }
}
