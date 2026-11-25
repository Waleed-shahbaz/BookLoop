package com.bookloop.model;

import java.util.Collection;
import java.util.List;

/** In-memory view of persisted wishlist items. */
public final class Wishlist {
    private final List<WishlistItem> items;

    public Wishlist(Collection<WishlistItem> items) {
        this.items = List.copyOf(ModelValidation.required(items, "Wishlist items"));
    }

    public List<WishlistItem> getItems() {
        return items;
    }
}
