package com.rahmah.shoppingcart.event;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Append-only record of a change to the cart, read by downstream consumers via the event feed.
 * <p>
 * {@code itemId} and {@code productId} are plain columns, deliberately not foreign keys, so the
 * event history survives deletion of the cart item it refers to.
 */
@Entity
@Table(name = "cart_event")
public class CartEvent {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Plain VARCHAR (not a native DB enum) so new event types can be added without a schema change
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "event_type", nullable = false, length = 32)
    private EventType eventType;

    @Column(name = "cart_id", nullable = false)
    private Long cartId;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "product_id", nullable = false, length = 100)
    private String productId;

    /** Signed change: positive for additions, negative for removals. */
    @Column(name = "quantity_change", nullable = false)
    private int quantityChange;

    /** Quantity of the cart line after this event; 0 when the line was removed. */
    @Column(name = "new_quantity", nullable = false)
    private int newQuantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "schema_version", nullable = false)
    private int schemaVersion;

    protected CartEvent() {
        // required by JPA
    }

    public CartEvent(EventType eventType, Long cartId, Long itemId, String productId,
                     int quantityChange, int newQuantity, BigDecimal unitPrice, Instant occurredAt) {
        this.eventType = eventType;
        this.cartId = cartId;
        this.itemId = itemId;
        this.productId = productId;
        this.quantityChange = quantityChange;
        this.newQuantity = newQuantity;
        this.unitPrice = unitPrice;
        this.occurredAt = occurredAt;
        this.schemaVersion = CURRENT_SCHEMA_VERSION;
    }

    public Long getId() {
        return id;
    }

    public EventType getEventType() {
        return eventType;
    }

    public Long getCartId() {
        return cartId;
    }

    public Long getItemId() {
        return itemId;
    }

    public String getProductId() {
        return productId;
    }

    public int getQuantityChange() {
        return quantityChange;
    }

    public int getNewQuantity() {
        return newQuantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public int getSchemaVersion() {
        return schemaVersion;
    }
}
