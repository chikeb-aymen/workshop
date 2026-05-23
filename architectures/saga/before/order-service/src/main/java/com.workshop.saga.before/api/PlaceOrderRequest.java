package com.workshop.saga.before.api;

import java.util.List;

public record PlaceOrderRequest(
        String customerId,
        String paymentToken,
        List<OrderItemRequest> items) {}
