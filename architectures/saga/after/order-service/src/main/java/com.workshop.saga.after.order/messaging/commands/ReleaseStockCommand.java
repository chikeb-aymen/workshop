package com.workshop.saga.after.order.messaging.commands;

public record ReleaseStockCommand(
        String sagaId,
        String orderId
) {}
