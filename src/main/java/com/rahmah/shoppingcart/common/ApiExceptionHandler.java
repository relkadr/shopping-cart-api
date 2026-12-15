package com.rahmah.shoppingcart.common;

import com.rahmah.shoppingcart.cart.CartExceptions.ItemNotFoundException;
import com.rahmah.shoppingcart.cart.CartExceptions.ProductConflictException;
import com.rahmah.shoppingcart.cart.CartExceptions.QuantityOverflowException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Map;
import java.util.TreeMap;

/**
 * Maps errors to RFC 9457 {@link ProblemDetail} responses. The base class already handles Spring MVC
 * errors (malformed JSON, type mismatches, parameter validation) as 400 ProblemDetails.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    // Deleting an item that doesn't exist → 404
    @ExceptionHandler(ItemNotFoundException.class)
    ProblemDetail handleNotFound(ItemNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Cart item not found", e.getMessage());
    }

    // Same product ID, different name or price → 409
    @ExceptionHandler(ProductConflictException.class)
    ProblemDetail handleConflict(ProductConflictException e) {
        return problem(HttpStatus.CONFLICT, "Conflicting product details", e.getMessage());
    }

    // Quantity would exceed Integer.MAX_VALUE → 422
    @ExceptionHandler(QuantityOverflowException.class)
    ProblemDetail handleOverflow(QuantityOverflowException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Quantity limit exceeded", e.getMessage());
    }

    /** Invalid request body → 400, with per-field messages in "errors" (e.g. {"quantity": "must be greater than 0"}). */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> errors = new TreeMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "Invalid request", "Request validation failed");
        body.setProperty("errors", errors);
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    // Builds the RFC 9457 error body: status, title, detail
    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
