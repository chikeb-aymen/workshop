package com.workshop.saga.before.service;

import com.workshop.saga.before.api.OrderItemRequest;
import com.workshop.saga.before.api.PlaceOrderRequest;
import com.workshop.saga.before.client.InventoryClient;
import com.workshop.saga.before.client.PaymentClient;
import com.workshop.saga.before.domain.Order;
import com.workshop.saga.before.domain.OrderItem;
import com.workshop.saga.before.domain.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class OrderService {

    private static final Logger LOGGER = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orderRepository;
    private final InventoryClient inventoryClient;
    private final PaymentClient paymentClient;

    public OrderService(OrderRepository orderRepository, InventoryClient inventoryClient, PaymentClient paymentClient) {
        this.orderRepository = orderRepository;
        this.inventoryClient = inventoryClient;
        this.paymentClient = paymentClient;
    }

    @Transactional
    public Order placeOrder(PlaceOrderRequest request) {
        List<OrderItem> items = request.items().stream()
                .map(i -> new OrderItem(i.skuId(), i.quantity(), i.unitPrice()))
                .toList();

        Order order = new Order(UUID.randomUUID().toString(), request.customerId(), items);
        orderRepository.save(order);

        // ── STEP 1: Reserve stock
        // PROBLEM: if reserveStock() succeeds and the next step fails, we must undo
        // this manually. There is no framework helping us. It is raw try/catch.
        try {
            inventoryClient.reserveStock(order.getId(), request.items());
        } catch (Exception e) {
            // Stock unavailable or InventoryService is down.
            // @Transactional rolls back the DB — the order row is deleted.
            // Nothing else needs undoing yet. This case is "clean".
            order.setStatus("CANCELLED");
            orderRepository.save(order);
            throw new RuntimeException("Stock reservation failed for order: " + order.getId(), e);
        }

        // ── STEP 2: Charge the customer
        // PROBLEM: stock is now reserved. If chargeCard() fails, we MUST release
        // the reservation or InventoryService will hold those units forever.
        try {
            String chargeId = paymentClient.chargeCard(
                    order.getId(),
                    order.getTotalAmount(),
                    request.paymentToken()
            );
            LOGGER.info("Payment successful. orderId={} chargeId={}", order.getId(), chargeId);

        } catch (Exception paymentEx) {

            // PROBLEM: compensation can itself fail.
            // releaseStock() is an HTTP call. If InventoryService is degraded at this
            // exact moment, it will throw. The outer catch swallows it. The result:
            //   - stock is reserved
            //   - no payment was taken
            //   - no alert fires
            //   - the inconsistency is invisible until a human finds it
            try {
                inventoryClient.releaseStock(order.getId());
            } catch (Exception releaseEx) {
                // SILENT FAILURE: compensation failed. Stock will remain reserved
                // for an order that will never be fulfilled. No retry. No visibility.
                LOGGER.warn("Failed to release stock reservation for order {}. " + "Manual intervention required.", order.getId(), releaseEx);
            }

            order.setStatus("CANCELLED");
            orderRepository.save(order);
            throw new RuntimeException("Payment failed for order: " + order.getId(), paymentEx);
        }

        // ── STEP 3: Confirm the order
        // PROBLEM: if the JVM is killed here — after chargeCard() succeeded but before
        // this save completes — the customer was charged but the order is stuck PENDING.
        // There is no recovery process. No retry. The customer calls support.
        order.setStatus("CONFIRMED");
        orderRepository.save(order);

        return order;
    }

    public Optional<Order> findById(String orderId) {
        return orderRepository.findById(orderId);
    }
}
