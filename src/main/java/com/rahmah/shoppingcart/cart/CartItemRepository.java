package com.rahmah.shoppingcart.cart;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * Data access for cart lines. Spring Data generates the implementation at startup, including the
 * query for {@code findByProductId}, which it derives from the method name.
 */
public interface CartItemRepository extends JpaRepository<CartItem, Long> {

    Optional<CartItem> findByProductId(String productId);
}
