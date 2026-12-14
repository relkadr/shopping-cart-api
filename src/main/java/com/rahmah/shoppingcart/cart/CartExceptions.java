package com.rahmah.shoppingcart.cart;

/** Business-rule failures raised by {@link CartService}; mapped to HTTP responses by the API exception handler. */
public final class CartExceptions {

    private CartExceptions() {
    }

    /** No cart line with the given ID exists (404). */
    public static class ItemNotFoundException extends RuntimeException {
        public ItemNotFoundException(long id) {
            super("Cart item " + id + " does not exist");
        }
    }

    /** The product is already in the cart with a different name or price (409). */
    public static class ProductConflictException extends RuntimeException {
        public ProductConflictException(String productId) {
            super("Product " + productId + " is already in the cart with a different name or price");
        }
    }

    /** Adding the requested quantity would exceed the maximum supported quantity (422). */
    public static class QuantityOverflowException extends RuntimeException {
        public QuantityOverflowException(String productId) {
            super("Adding this quantity would exceed the maximum quantity of " + Integer.MAX_VALUE
                    + " for product " + productId);
        }
    }
}
