package com.rahmah.shoppingcart.event;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.Limit;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Durable, pull-based event feed. Each downstream consumer stores the last event ID it processed and
 * polls with {@code afterId}. Reading never deletes events, so consumers are independent of each other.
 * Event IDs are increasing but may have gaps (e.g. after a rolled-back transaction).
 */
@RestController
@RequestMapping("/api/events")
public class EventController {

    static final int MAX_LIMIT = 1000;

    private final CartEventRepository repository;

    public EventController(CartEventRepository repository) {
        this.repository = repository;
    }

    // GET /api/events?afterId=0&limit=100 → events with id > afterId, oldest first, at most limit.
    // Negative afterId or limit outside 1–1000 → 400. Read-only: nothing is deleted.
    @GetMapping
    public List<CartEventResponse> listEvents(
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "100") @Min(1) @Max(MAX_LIMIT) int limit) {
        return repository.findByIdGreaterThanOrderByIdAsc(afterId, Limit.of(limit)).stream()
                .map(CartEventResponse::from)
                .toList();
    }
}
