package com.rahmah.shoppingcart.event;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CartEventRepository extends JpaRepository<CartEvent, Long> {

    /** Returns events with an ID strictly greater than {@code afterId}, oldest first, at most {@code limit}. */
    List<CartEvent> findByIdGreaterThanOrderByIdAsc(long afterId, Limit limit);
}
