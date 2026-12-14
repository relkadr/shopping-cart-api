package com.rahmah.shoppingcart.cart;

import java.math.BigDecimal;

public record CartItemResponse(Long id, String productId, String name, int quantity, BigDecimal price) {

    static CartItemResponse from(CartItem item) {
        return new CartItemResponse(item.getId(), item.getProductId(), item.getName(),
                item.getQuantity(), item.getPrice());
    }
}
