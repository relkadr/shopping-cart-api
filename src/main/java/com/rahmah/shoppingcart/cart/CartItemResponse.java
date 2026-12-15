package com.rahmah.shoppingcart.cart;

import java.math.BigDecimal;

/** JSON shape of a cart line returned by the API. Keeps the JPA entity out of the API contract. */
public record CartItemResponse(Long id, String productId, String name, int quantity, BigDecimal price) {

    // Entity → DTO
    static CartItemResponse from(CartItem item) {
        return new CartItemResponse(item.getId(), item.getProductId(), item.getName(),
                item.getQuantity(), item.getPrice());
    }
}
