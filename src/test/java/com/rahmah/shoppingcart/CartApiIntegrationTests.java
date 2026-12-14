package com.rahmah.shoppingcart;

import com.rahmah.shoppingcart.cart.CartItem;
import com.rahmah.shoppingcart.cart.CartItemRepository;
import com.rahmah.shoppingcart.event.CartEvent;
import com.rahmah.shoppingcart.event.CartEventRepository;
import com.rahmah.shoppingcart.event.EventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class CartApiIntegrationTests {

    private static final Sort BY_ID = Sort.by("id");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CartItemRepository items;

    @Autowired
    private CartEventRepository events;

    @BeforeEach
    void cleanDatabase() {
        events.deleteAll();
        items.deleteAll();
    }

    // ---- GET /api/cart/items ----

    @Test
    void emptyCartReturnsEmptyArray() throws Exception {
        mvc.perform(get("/api/cart/items"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void listsItems() throws Exception {
        add("SKU-1", "Mug", 2, "9.50");
        add("SKU-2", "Pen", 1, "1.00");

        mvc.perform(get("/api/cart/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.productId == 'SKU-1')].quantity").value(2));
    }

    // ---- POST /api/cart/items ----

    @Test
    void addingNewProductReturns201AndPublishesItemAdded() throws Exception {
        add("SKU-1", "Mug", 2, "9.5")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.productId").value("SKU-1"))
                .andExpect(jsonPath("$.name").value("Mug"))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.price").value(9.50));

        CartItem item = items.findByProductId("SKU-1").orElseThrow();
        CartEvent event = singleEvent();
        assertThat(event.getEventType()).isEqualTo(EventType.ITEM_ADDED);
        assertThat(event.getCartId()).isEqualTo(1L);
        assertThat(event.getItemId()).isEqualTo(item.getId());
        assertThat(event.getQuantityChange()).isEqualTo(2);
        assertThat(event.getNewQuantity()).isEqualTo(2);
        assertThat(event.getUnitPrice()).isEqualByComparingTo("9.50");
        assertThat(event.getSchemaVersion()).isEqualTo(1);
        assertThat(event.getOccurredAt()).isNotNull();
    }

    @Test
    void addingExistingProductIncreasesQuantityAndReturns200() throws Exception {
        add("SKU-1", "Mug", 2, "9.50");
        // Same price with a different scale is not a conflict
        add("SKU-1", "Mug", 3, "9.5")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(5));

        assertThat(items.count()).isEqualTo(1);
        List<CartEvent> all = events.findAll(BY_ID);
        assertThat(all).hasSize(2);
        assertThat(all.get(1).getQuantityChange()).isEqualTo(3);
        assertThat(all.get(1).getNewQuantity()).isEqualTo(5);
    }

    @Test
    void conflictingNameReturns409WithoutChangesOrEvents() throws Exception {
        add("SKU-1", "Mug", 2, "9.50");

        add("SKU-1", "Cup", 1, "9.50")
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));

        assertThat(items.findByProductId("SKU-1").orElseThrow().getQuantity()).isEqualTo(2);
        assertThat(events.count()).isEqualTo(1);
    }

    @Test
    void conflictingPriceReturns409() throws Exception {
        add("SKU-1", "Mug", 2, "9.50");

        add("SKU-1", "Mug", 1, "9.99").andExpect(status().isConflict());

        assertThat(events.count()).isEqualTo(1);
    }

    @Test
    void quantityOverflowReturns422WithoutChangesOrEvents() throws Exception {
        add("SKU-1", "Mug", Integer.MAX_VALUE, "9.50").andExpect(status().isCreated());

        add("SKU-1", "Mug", 1, "9.50")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.status").value(422));

        assertThat(items.findByProductId("SKU-1").orElseThrow().getQuantity()).isEqualTo(Integer.MAX_VALUE);
        assertThat(events.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":\"Mug\",\"quantity\":1,\"price\":1.00}",                              // missing productId
            "{\"productId\":\" \",\"name\":\"Mug\",\"quantity\":1,\"price\":1.00}",          // blank productId
            "{\"productId\":\"SKU-1\",\"name\":\"\",\"quantity\":1,\"price\":1.00}",         // blank name
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"price\":1.00}",                     // missing quantity
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"quantity\":0,\"price\":1.00}",      // zero quantity
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"quantity\":-1,\"price\":1.00}",     // negative quantity
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"quantity\":1}",                     // missing price
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"quantity\":1,\"price\":-0.01}",     // negative price
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"quantity\":1,\"price\":1.999}",     // 3 decimals
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"quantity\":1,\"price\":123456789012345678.00}", // 18 integer digits
            "{\"productId\":\"SKU-1\",\"name\":\"Mug\",\"quantity\":2147483648,\"price\":1.00}",        // quantity > int
            "{not json"
    })
    void invalidRequestsReturn400WithoutChangesOrEvents(String body) throws Exception {
        mvc.perform(post("/api/cart/items").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(items.count()).isZero();
        assertThat(events.count()).isZero();
    }

    @Test
    void validationErrorsListTheInvalidFields() throws Exception {
        mvc.perform(post("/api/cart/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":\"\",\"name\":\"Mug\",\"quantity\":0,\"price\":1.00}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.productId").exists())
                .andExpect(jsonPath("$.errors.quantity").exists());
    }

    @Test
    void stringLengthsAreLimitedToColumnSizes() throws Exception {
        add("x".repeat(101), "Mug", 1, "1.00").andExpect(status().isBadRequest());
        add("SKU-1", "x".repeat(256), 1, "1.00").andExpect(status().isBadRequest());
        add("x".repeat(100), "x".repeat(255), 1, "1.00").andExpect(status().isCreated());
    }

    // ---- DELETE /api/cart/items/{id} ----

    @Test
    void deletingItemReturns204AndPublishesItemRemoved() throws Exception {
        add("SKU-1", "Mug", 3, "9.50");
        long id = items.findByProductId("SKU-1").orElseThrow().getId();

        mvc.perform(delete("/api/cart/items/{id}", id)).andExpect(status().isNoContent());

        assertThat(items.findById(id)).isEmpty();
        List<CartEvent> all = events.findAll(BY_ID);
        assertThat(all).hasSize(2); // ITEM_ADDED is retained after the item is deleted
        CartEvent removed = all.get(1);
        assertThat(removed.getEventType()).isEqualTo(EventType.ITEM_REMOVED);
        assertThat(removed.getItemId()).isEqualTo(id);
        assertThat(removed.getProductId()).isEqualTo("SKU-1");
        assertThat(removed.getQuantityChange()).isEqualTo(-3);
        assertThat(removed.getNewQuantity()).isZero();
        assertThat(removed.getUnitPrice()).isEqualByComparingTo("9.50");
    }

    @Test
    void deletingUnknownItemReturns404WithoutEvent() throws Exception {
        mvc.perform(delete("/api/cart/items/{id}", 999_999))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));

        assertThat(events.count()).isZero();
    }

    @Test
    void deletingTwiceReturns404TheSecondTime() throws Exception {
        add("SKU-1", "Mug", 1, "9.50");
        long id = items.findByProductId("SKU-1").orElseThrow().getId();

        mvc.perform(delete("/api/cart/items/{id}", id)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/cart/items/{id}", id)).andExpect(status().isNotFound());

        assertThat(events.count()).isEqualTo(2);
    }

    // ---- GET /api/events ----

    @Test
    void eventFeedPagesWithAfterIdAndLimitInAscendingOrder() throws Exception {
        add("SKU-1", "Mug", 1, "1.00");
        add("SKU-2", "Pen", 1, "1.00");
        add("SKU-3", "Cap", 1, "1.00");
        List<Long> ids = events.findAll().stream().map(CartEvent::getId).sorted().toList();

        mvc.perform(get("/api/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].id").value(ids.get(0)))
                .andExpect(jsonPath("$[0].eventType").value("ITEM_ADDED"))
                .andExpect(jsonPath("$[0].cartId").value(1))
                .andExpect(jsonPath("$[0].schemaVersion").value(1))
                .andExpect(jsonPath("$[0].occurredAt").isString());

        mvc.perform(get("/api/events").param("afterId", ids.get(0).toString()).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(ids.get(1)));

        mvc.perform(get("/api/events").param("afterId", ids.get(2).toString()))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void readingEventsDoesNotDeleteThem() throws Exception {
        add("SKU-1", "Mug", 1, "1.00");

        mvc.perform(get("/api/events")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/events")).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void eventFeedDefaultsToLimitOf100() throws Exception {
        for (int i = 0; i < 101; i++) {
            add("SKU-" + i, "Item", 1, "1.00");
        }

        mvc.perform(get("/api/events")).andExpect(jsonPath("$", hasSize(100)));
        mvc.perform(get("/api/events").param("limit", "1000")).andExpect(jsonPath("$", hasSize(101)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"afterId=-1", "limit=0", "limit=-5", "limit=1001", "afterId=abc", "limit=abc"})
    void invalidEventFeedParametersReturn400(String query) throws Exception {
        mvc.perform(get("/api/events?" + query))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    // ---- helpers ----

    private ResultActions add(String productId, String name, long quantity, String price) throws Exception {
        String body = """
                {"productId":"%s","name":"%s","quantity":%d,"price":%s}
                """.formatted(productId, name, quantity, new BigDecimal(price).toPlainString());
        return mvc.perform(post("/api/cart/items").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private CartEvent singleEvent() {
        List<CartEvent> all = events.findAll();
        assertThat(all).hasSize(1);
        return all.getFirst();
    }
}
