package com.rahmah.shoppingcart;

import com.rahmah.shoppingcart.cart.CartItem;
import com.rahmah.shoppingcart.cart.CartItemRepository;
import com.rahmah.shoppingcart.event.CartEvent;
import com.rahmah.shoppingcart.event.CartEventRepository;
import com.rahmah.shoppingcart.event.EventType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
class RepositoryTests {

    @Autowired
    private CartItemRepository items;

    @Autowired
    private CartEventRepository events;

    @Autowired
    private EntityManager entityManager;

    @Test
    void findsItemByProductIdAndPersistsPriceWithScale2() {
        items.saveAndFlush(new CartItem("SKU-1", "Mug", 2, new BigDecimal("9.5")));
        entityManager.clear();

        CartItem found = items.findByProductId("SKU-1").orElseThrow();
        assertThat(found.getId()).isNotNull();
        assertThat(found.getQuantity()).isEqualTo(2);
        assertThat(found.getPrice()).isEqualTo(new BigDecimal("9.50"));
        assertThat(items.findByProductId("missing")).isEmpty();
    }

    @Test
    void rejectsDuplicateProductId() {
        items.saveAndFlush(new CartItem("SKU-1", "Mug", 1, new BigDecimal("9.50")));

        assertThatThrownBy(() -> items.saveAndFlush(new CartItem("SKU-1", "Mug", 1, new BigDecimal("9.50"))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void increaseQuantityDetectsOverflow() {
        CartItem item = new CartItem("SKU-1", "Mug", Integer.MAX_VALUE, BigDecimal.ONE);

        assertThatThrownBy(() -> item.increaseQuantity(1)).isInstanceOf(ArithmeticException.class);
        assertThat(item.getQuantity()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void pagesEventsAfterIdInAscendingOrderWithLimit() {
        List<CartEvent> saved = events.saveAllAndFlush(List.of(
                event(EventType.ITEM_ADDED, 1), event(EventType.ITEM_ADDED, 2),
                event(EventType.ITEM_ADDED, 3), event(EventType.ITEM_REMOVED, -3)));
        long firstId = saved.getFirst().getId();

        List<CartEvent> page = events.findByIdGreaterThanOrderByIdAsc(firstId, Limit.of(2));

        assertThat(page).extracting(CartEvent::getId).containsExactly(firstId + 1, firstId + 2);
        assertThat(events.findByIdGreaterThanOrderByIdAsc(0, Limit.of(100))).hasSize(4);
        assertThat(events.findByIdGreaterThanOrderByIdAsc(saved.getLast().getId(), Limit.of(100))).isEmpty();
    }

    @Test
    void storesEventTypeAsString() {
        CartEvent saved = events.saveAndFlush(event(EventType.ITEM_REMOVED, -1));

        Object stored = entityManager
                .createNativeQuery("select event_type from cart_event where id = :id")
                .setParameter("id", saved.getId())
                .getSingleResult();
        assertThat(stored).isEqualTo("ITEM_REMOVED");
        assertThat(saved.getSchemaVersion()).isEqualTo(CartEvent.CURRENT_SCHEMA_VERSION);
    }

    @Test
    void eventsSurviveDeletionOfTheirCartItem() {
        CartItem item = items.saveAndFlush(new CartItem("SKU-1", "Mug", 1, new BigDecimal("9.50")));
        CartEvent added = events.saveAndFlush(new CartEvent(EventType.ITEM_ADDED, 1L, item.getId(),
                "SKU-1", 1, 1, item.getPrice(), Instant.now()));

        items.delete(item);
        items.flush();
        entityManager.clear();

        assertThat(items.findById(item.getId())).isEmpty();
        CartEvent reloaded = events.findById(added.getId()).orElseThrow();
        assertThat(reloaded.getItemId()).isEqualTo(item.getId());
    }

    private static CartEvent event(EventType type, int change) {
        return new CartEvent(type, 1L, 42L, "SKU-1", change, Math.max(change, 0),
                new BigDecimal("9.50"), Instant.now());
    }
}
