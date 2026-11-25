package com.bookloop.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import org.hibernate.annotations.Nationalized;

@Entity
@DiscriminatorValue("MEMBER")
public class Member extends User {
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "university_id")
    private University university;

    @Column(name = "points")
    private int points;

    @Column(name = "trust_rating", precision = 3, scale = 2)
    private BigDecimal trustRating = new BigDecimal("3.00");

    @Nationalized
    @Column(name = "city", length = 50)
    private String city;

    @Nationalized
    @Column(name = "area", length = 50)
    private String area;

    protected Member() {
    }

    public Member(String name, String email, String passwordHash, University university) {
        super(name, email, passwordHash);
        setUniversity(university);
    }

    @Override
    public UserRole getRole() {
        return UserRole.MEMBER;
    }

    public University getUniversity() {
        return university;
    }

    public void setUniversity(University university) {
        this.university = ModelValidation.required(university, "University");
    }

    public int getPoints() {
        return points;
    }

    public void setPoints(int points) {
        if (points < 0) {
            throw new IllegalArgumentException("Points cannot be negative");
        }
        this.points = points;
    }

    public BigDecimal getTrustRating() {
        return trustRating;
    }

    public void setTrustRating(BigDecimal trustRating) {
        BigDecimal value = ModelValidation.required(trustRating, "Trust rating");
        if (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(5)) > 0) {
            throw new IllegalArgumentException("Trust rating must be between 0 and 5");
        }
        try {
            this.trustRating = value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Trust rating supports up to two decimal places", exception);
        }
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = ModelValidation.optionalText(city, "City", 50);
    }

    public String getArea() {
        return area;
    }

    public void setArea(String area) {
        this.area = ModelValidation.optionalText(area, "Area", 50);
    }
}
