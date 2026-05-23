package com.workshop.saga.before.client;

import com.workshop.saga.before.api.OrderItemRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

/**
 * HTTP client for InventoryService.
 *
 * PROBLEM: there is no idempotency key on reserveStock() or releaseStock().
 * If the caller retries either call (timeout, network blip), InventoryService
 * will process the request twice: double reservation or double release.
 *
 * PROBLEM: there is no circuit breaker, timeout configuration, or retry policy here.
 * A slow InventoryService will block the calling thread for as long as the HTTP
 * connection sits open (by default), indefinitely.
 */
@Component
public class InventoryClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public InventoryClient(RestTemplate restTemplate, @Value("${services.inventory.url}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    public void reserveStock(String orderId, List<OrderItemRequest> items) {
        restTemplate.postForObject(baseUrl + "/api/inventory/reserve", Map.of("orderId", orderId, "items", items), Void.class);
    }

    public void releaseStock(String orderId) {
        restTemplate.postForObject(baseUrl + "/api/inventory/release", Map.of("orderId", orderId), Void.class);
    }
}
