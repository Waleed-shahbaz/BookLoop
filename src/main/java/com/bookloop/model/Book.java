package com.bookloop.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "BOOK", schema = "dbo")
public class Book {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "book_id")
    private int bookId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private Member owner;

    @Nationalized
    @Column(name = "title", nullable = false, length = 150)
    private String title;

    @Nationalized
    @Column(name = "author", nullable = false, length = 100)
    private String author;

    @Nationalized
    @Column(name = "category", nullable = false, length = 50)
    private String category;

    @Enumerated(EnumType.STRING)
    @Column(name = "book_condition", nullable = false, length = 8)
    private Condition condition;

    @Column(name = "point_value", nullable = false)
    private int pointValue;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false, length = 6)
    private Visibility visibility;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 9)
    private BookStatus status = BookStatus.AVAILABLE;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted;

    protected Book() {
    }

    public Book(Member owner, String title, String author, String category, Condition condition, int pointValue, Visibility visibility) {
        setOwner(owner);
        setTitle(title);
        setAuthor(author);
        setCategory(category);
        setCondition(condition);
        setPointValue(pointValue);
        setVisibility(visibility);
    }

    public int getBookId() {
        return bookId;
    }

    public Member getOwner() {
        return owner;
    }

    public void setOwner(Member owner) {
        this.owner = ModelValidation.required(owner, "owner");
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = ModelValidation.text(title, "title", 150);
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = ModelValidation.text(author, "author", 100);
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = ModelValidation.text(category, "category", 50);
    }

    public Condition getCondition() {
        return condition;
    }

    public void setCondition(Condition condition) {
        this.condition = ModelValidation.required(condition, "condition");
    }

    public int getPointValue() {
        return pointValue;
    }

    public void setPointValue(int pointValue) {
        if (pointValue < 1 || pointValue > 100) {
            throw new IllegalArgumentException("Book points must be between 1 and 100");
        }
        this.pointValue = pointValue;
    }

    public Visibility getVisibility() {
        return visibility;
    }

    public void setVisibility(Visibility visibility) {
        this.visibility = ModelValidation.required(visibility, "visibility");
    }

    public BookStatus getStatus() {
        return status;
    }

    public void setStatus(BookStatus status) {
        this.status = ModelValidation.required(status, "status");
    }

    public boolean isDeleted() {
        return deleted;
    }

    public void setDeleted(boolean deleted) {
        this.deleted = deleted;
    }
}
