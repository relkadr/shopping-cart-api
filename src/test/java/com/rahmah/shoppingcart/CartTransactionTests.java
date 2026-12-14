package com.rahmah.shoppingcart;

import com.rahmah.shoppingcart.cart.AddItemRequest;
import com.rahmah.shoppingcart.cart.CartItem;
import com.rahmah.shoppingcart.cart.CartItemRepository;
import com.rahmah.shoppingcart.cart.CartService;
import com.rahmah.shoppingcart.event.CartEventRepository;
import com.rahmah.shoppingcart.event.EventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Verifies that a failure to persist the event rolls back the cart modification. */
@SpringBootTest
class CartTransactionTests {

    @MockitoBean
    private EventPublisher eventPublisher;

    @Autowired
    private CartService cartService;

    @Autowired
    private CartItemRepository items;

    @Autowired
    private CartEventRepository events;

    @BeforeEach
    void setUp() {
        events.deleteAll();
        items.deleteAll();
        when(eventPublisher.publish(any(), anyLong(), anyLong(), anyString(), anyInt(), anyInt(), any()))
                .thenThrow(new IllegalStateException("simulated event store failure"));
    }

    @Test
    void failedEventRollsBackNewItem() {
        assertThatThrownBy(() -> cartService.addItem(request(2)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(items.count()).isZero();
    }

    @Test
    void failedEventRollsBackQuantityIncrease() {
        items.save(new CartItem("SKU-1", "Mug", 2, new BigDecimal("9.50")));

        assertThatThrownBy(() -> cartService.addItem(request(3)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(items.findByProductId("SKU-1").orElseThrow().getQuantity()).isEqualTo(2);
    }

    @Test
    void failedEventRollsBackRemoval() {
        CartItem item = items.save(new CartItem("SKU-1", "Mug", 2, new BigDecimal("9.50")));

        assertThatThrownBy(() -> cartService.removeItem(item.getId()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(items.findById(item.getId())).isPresent();
    }

    private static AddItemRequest request(int quantity) {
        return new AddItemRequest("SKU-1", "Mug", quantity, new BigDecimal("9.50"));
    }
}
