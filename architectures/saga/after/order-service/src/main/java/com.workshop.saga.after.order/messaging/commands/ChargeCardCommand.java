package com.workshop.saga.after.order.messaging.commands;

import java.math.BigDecimal;

public record ChargeCardCommand(
        String sagaId,
        String orderId,
        BigDecimal amount) {}
