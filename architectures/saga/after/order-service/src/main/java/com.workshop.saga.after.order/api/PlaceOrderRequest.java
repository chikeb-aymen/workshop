package com.workshop.saga.after.order.api;

import java.util.List;

public record PlaceOrderRequest(
        String customerId,
        String paymentToken,
        List<OrderItemRequest> items) {
}
