package com.rahmah.shoppingcart.cart;

import com.rahmah.shoppingcart.cart.CartExceptions.ItemNotFoundException;
import com.rahmah.shoppingcart.cart.CartExceptions.ProductConflictException;
import com.rahmah.shoppingcart.cart.CartExceptions.QuantityOverflowException;
import com.rahmah.shoppingcart.event.EventPublisher;
import com.rahmah.shoppingcart.event.EventType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Cart business logic. Every mutation changes the cart and appends its event in one transaction.
 * <p>
 * <b>Concurrency:</b> all mutations run under a single in-process lock that is held around the
 * whole transaction, including commit or rollback. This prevents lost quantity updates, and because
 * event IDs are then assigned and committed strictly in order, consumers polling with {@code afterId}
 * cannot skip an event. <b>This only works for a single application instance</b>; running several
 * instances would need a database-level lock or a broker.
 */
@Service
public class CartService {

    /** The application supports a single default cart. */
    public static final long DEFAULT_CART_ID = 1L;

    private final CartItemRepository items;
    private final EventPublisher events;
    private final TransactionTemplate transactionTemplate;
    private final ReentrantLock writeLock = new ReentrantLock();

    // Constructor injection: Spring passes in the repository, publisher and transaction manager
    public CartService(CartItemRepository items, EventPublisher events, PlatformTransactionManager transactionManager) {
        this.items = items;
        this.events = events;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // Read only: no lock and no event; entities mapped to DTOs
    @Transactional(readOnly = true)
    public List<CartItemResponse> listItems() {
        return items.findAll().stream().map(CartItemResponse::from).toList();
    }

    /**
     * Adds a product, or increases its quantity if it is already in the cart.
     * New product → insert (201). Same ID, name and price → add quantity (200).
     * Different name or price → 409. Overflow → 422. Then writes ITEM_ADDED in the same transaction.
     */
    public AddResult addItem(AddItemRequest request) {
        // Normalise to the column scale so the response matches what is stored (validation guarantees <= 2 decimals).
        BigDecimal price = request.price().setScale(2, RoundingMode.UNNECESSARY);
        int quantity = request.quantity();

        return inWriteTransaction(() -> {
            Optional<CartItem> existing = items.findByProductId(request.productId());
            boolean created = existing.isEmpty();
            CartItem item;

            if (created) {
                item = items.save(new CartItem(request.productId(), request.name(), quantity, price));
            } else {
                item = existing.get();
                // compareTo, not equals: 9.5 and 9.50 are the same price
                if (!item.getName().equals(request.name()) || item.getPrice().compareTo(price) != 0) {
                    throw new ProductConflictException(request.productId());
                }
                try {
                    item.increaseQuantity(quantity);
                } catch (ArithmeticException e) {
                    throw new QuantityOverflowException(request.productId());
                }
            }

            events.publish(EventType.ITEM_ADDED, DEFAULT_CART_ID, item.getId(), item.getProductId(),
                    quantity, item.getQuantity(), item.getPrice());
            return new AddResult(CartItemResponse.from(item), created);
        });
    }

    /**
     * Removes the whole cart line with the given generated item ID.
     * Missing → 404. Otherwise writes ITEM_REMOVED (−quantity, newQuantity 0), then deletes, in one transaction.
     */
    public void removeItem(long id) {
        inWriteTransaction(() -> {
            CartItem item = items.findById(id).orElseThrow(() -> new ItemNotFoundException(id));
            // Event is built from the item before it is deleted
            events.publish(EventType.ITEM_REMOVED, DEFAULT_CART_ID, item.getId(), item.getProductId(),
                    -item.getQuantity(), 0, item.getPrice());
            items.delete(item);
            return null;
        });
    }

    /**
     * Runs {@code work} in a new transaction while holding the write lock. The lock is released only
     * after {@link TransactionTemplate#execute} returns, i.e. after commit or rollback. Any exception
     * thrown by {@code work} rolls the transaction back, so no event is stored for a failed change.
     * Why not @Transactional? Its commit happens after the method returns, i.e. after the lock is released.
     */
    private <T> T inWriteTransaction(Supplier<T> work) {
        writeLock.lock();
        try {
            return transactionTemplate.execute(status -> work.get());
        } finally {
            writeLock.unlock();
        }
    }

    // Tells the controller whether to answer 201 (created) or 200 (quantity increased)
    public record AddResult(CartItemResponse item, boolean created) {
    }
}
