package com.workshop.saga.after.order.api;

import java.math.BigDecimal;

public record OrderItemRequest(
        String skuId,
        int quantity,
        BigDecimal unitPrice) {}
