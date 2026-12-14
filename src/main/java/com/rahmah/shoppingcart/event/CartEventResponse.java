package com.rahmah.shoppingcart.event;

import java.math.BigDecimal;
import java.time.Instant;

public record CartEventResponse(Long id, EventType eventType, Long cartId, Long itemId, String productId,
                                int quantityChange, int newQuantity, BigDecimal unitPrice,
                                Instant occurredAt, int schemaVersion) {

    static CartEventResponse from(CartEvent event) {
        return new CartEventResponse(event.getId(), event.getEventType(), event.getCartId(), event.getItemId(),
                event.getProductId(), event.getQuantityChange(), event.getNewQuantity(), event.getUnitPrice(),
                event.getOccurredAt(), event.getSchemaVersion());
    }
}
