package com.bookloop.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "WISHLIST_ITEM", schema = "dbo")
public class WishlistItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "item_id")
    private int itemId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private Member user;

    @Nationalized
    @Column(name = "title", nullable = false, length = 150)
    private String title;

    @Nationalized
    @Column(name = "category", length = 50)
    private String category;

    protected WishlistItem() {
    }

    public WishlistItem(Member user, String title, String category) {
        this.user = ModelValidation.required(user, "user");
        setTitle(title);
        setCategory(category);
    }

    public int getItemId() {
        return itemId;
    }

    public Member getUser() {
        return user;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = ModelValidation.text(title, "title", 150);
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = ModelValidation.optionalText(category, "category", 50);
    }
}
