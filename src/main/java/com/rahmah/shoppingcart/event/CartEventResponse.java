package com.rahmah.shoppingcart.event;

import java.math.BigDecimal;
import java.time.Instant;

/** JSON shape of an event in the feed ({@code GET /api/events}). Keeps the JPA entity out of the API contract. */
public record CartEventResponse(Long id, EventType eventType, Long cartId, Long itemId, String productId,
                                int quantityChange, int newQuantity, BigDecimal unitPrice,
                                Instant occurredAt, int schemaVersion) {

    // Entity → DTO
    static CartEventResponse from(CartEvent event) {
        return new CartEventResponse(event.getId(), event.getEventType(), event.getCartId(), event.getItemId(),
                event.getProductId(), event.getQuantityChange(), event.getNewQuantity(), event.getUnitPrice(),
                event.getOccurredAt(), event.getSchemaVersion());
    }
}
