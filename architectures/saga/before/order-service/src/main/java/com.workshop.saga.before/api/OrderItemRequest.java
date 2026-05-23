package com.workshop.saga.before.api;

import java.math.BigDecimal;

public record OrderItemRequest(
        String skuId,
        int quantity,
        BigDecimal unitPrice) {}
