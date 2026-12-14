package com.rahmah.shoppingcart;

import com.rahmah.shoppingcart.cart.AddItemRequest;
import com.rahmah.shoppingcart.cart.CartItemRepository;
import com.rahmah.shoppingcart.cart.CartService;
import com.rahmah.shoppingcart.event.CartEvent;
import com.rahmah.shoppingcart.event.CartEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Limit;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies that concurrent writes neither lose updates nor commit events out of ID order. */
@SpringBootTest
class CartConcurrencyTests {

    private static final int THREADS = 8;
    private static final int ADDS_PER_THREAD = 25;

    @Autowired
    private CartService cartService;

    @Autowired
    private CartItemRepository items;

    @Autowired
    private CartEventRepository events;

    @BeforeEach
    void cleanDatabase() {
        events.deleteAll();
        items.deleteAll();
    }

    @Test
    void concurrentAddsOfSameProductAreSerialized() throws Exception {
        AddItemRequest request = new AddItemRequest("SKU-1", "Mug", 1, new BigDecimal("9.50"));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int t = 0; t < THREADS; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < ADDS_PER_THREAD; i++) {
                        cartService.addItem(request);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(); // rethrows any failure, e.g. a unique-constraint violation
            }
        }

        int total = THREADS * ADDS_PER_THREAD;
        assertThat(items.count()).isEqualTo(1);
        assertThat(items.findByProductId("SKU-1").orElseThrow().getQuantity()).isEqualTo(total);

        // In ID order, newQuantity must be exactly 1, 2, ..., total: no lost updates, no reordering.
        List<CartEvent> feed = events.findByIdGreaterThanOrderByIdAsc(0, Limit.of(total + 1));
        assertThat(feed).hasSize(total);
        for (int i = 0; i < total; i++) {
            assertThat(feed.get(i).getNewQuantity()).isEqualTo(i + 1);
        }
    }
}
