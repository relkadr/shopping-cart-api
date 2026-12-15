package com.rahmah.shoppingcart.cart;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * HTTP layer for the cart: maps URLs to {@link CartService} calls and chooses the status codes.
 * Request bodies are validated ({@code @Valid}) before they reach the service. No business rules live here.
 */
@RestController
@RequestMapping("/api/cart/items")
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    // GET /api/cart/items → 200 with all items ([] when empty)
    @GetMapping
    public List<CartItemResponse> listItems() {
        return cartService.listItems();
    }

    /**
     * POST /api/cart/items → 201 when a new cart line is created, 200 when an existing line's quantity is
     * increased. @Valid failure → 400 before the service is called.
     */
    @PostMapping
    public ResponseEntity<CartItemResponse> addItem(@Valid @RequestBody AddItemRequest request) {
        CartService.AddResult result = cartService.addItem(request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.item());
    }

    // DELETE /api/cart/items/{id} → 204, or 404 if no such item (thrown by the service)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeItem(@PathVariable long id) {
        cartService.removeItem(id);
    }
}
