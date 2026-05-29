package com.workshop.saga.after.order.messaging.commands;

import java.util.List;

public record ReserveStockCommand(
        String sagaId,
        String orderId,
        List<ItemDto> items
) {
    public record ItemDto(String skuId, int quantity) {}
}
