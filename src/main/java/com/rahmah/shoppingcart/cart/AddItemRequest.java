package com.rahmah.shoppingcart.cart;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Request body for {@code POST /api/cart/items}. Limits mirror the {@link CartItem} columns:
 * product_id varchar(100), name varchar(255), price numeric(19,2).
 */
public record AddItemRequest(
        @NotBlank @Size(max = 100) String productId,
        @NotBlank @Size(max = 255) String name,
        @NotNull @Positive Integer quantity,
        @NotNull @DecimalMin("0.00") @Digits(integer = 17, fraction = 2) BigDecimal price) {
}
