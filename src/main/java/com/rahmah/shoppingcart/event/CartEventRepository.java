package com.rahmah.shoppingcart.event;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * Data access for the append-only event table. Events are written only through {@link EventPublisher}
 * and read by {@link EventController}; they are never updated or deleted by the application.
 */
public interface CartEventRepository extends JpaRepository<CartEvent, Long> {

    /** Returns events with an ID strictly greater than {@code afterId}, oldest first, at most {@code limit}. */
    List<CartEvent> findByIdGreaterThanOrderByIdAsc(long afterId, Limit limit);
}
