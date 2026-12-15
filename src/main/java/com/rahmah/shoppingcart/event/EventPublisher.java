package com.rahmah.shoppingcart.event;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Appends events to the durable event feed (the {@code cart_event} table).
 * <p>
 * {@link Propagation#MANDATORY} makes publishing fail fast unless it runs inside the caller's
 * transaction, so an event is always committed or rolled back together with the cart change it describes.
 */
@Component
public class EventPublisher {

    private final CartEventRepository repository;

    public EventPublisher(CartEventRepository repository) {
        this.repository = repository;
    }

    // Inserts one event row inside the caller's transaction; throws if no transaction is active
    @Transactional(propagation = Propagation.MANDATORY)
    public CartEvent publish(EventType type, long cartId, long itemId, String productId,
                             int quantityChange, int newQuantity, BigDecimal unitPrice) {
        return repository.save(new CartEvent(type, cartId, itemId, productId,
                quantityChange, newQuantity, unitPrice, Instant.now()));
    }
}
