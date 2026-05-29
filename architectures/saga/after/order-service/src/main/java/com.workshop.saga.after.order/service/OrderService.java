package com.workshop.saga.after.order.service;

import com.workshop.saga.after.order.api.PlaceOrderRequest;
import com.workshop.saga.after.order.domain.Order;
import com.workshop.saga.after.order.domain.OrderItem;
import com.workshop.saga.after.order.domain.OrderRepository;
import com.workshop.saga.after.order.saga.OrderSaga;
import com.workshop.saga.after.order.saga.OrderSagaOrchestrator;
import com.workshop.saga.after.order.saga.OrderSagaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * FIX: zero imports from InventoryClient or PaymentClient.
 * This service owns one responsibility: create the order and the SAGA state atomically.
 *
 * If this transaction commits   → Order (PENDING) + OrderSaga (STARTED) both exist.
 *                                 The orchestrator will drive the saga to completion.
 * If this transaction rolls back → Neither row exists. No saga is started. Clean state.
 * If the JVM dies after commit  → OrderSaga row survives. SagaRecoveryJob resumes it.
 */
@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderSagaRepository sagaRepository;
    private final OrderSagaOrchestrator orchestrator;

    public OrderService(OrderRepository orderRepository, OrderSagaRepository sagaRepository, OrderSagaOrchestrator orchestrator) {
        this.orderRepository = orderRepository;
        this.sagaRepository = sagaRepository;
        this.orchestrator = orchestrator;
    }

    @Transactional
    public Order placeOrder(PlaceOrderRequest request) {
        List<OrderItem> items = request.items().stream()
                .map(i -> new OrderItem(i.skuId(), i.quantity(), i.unitPrice()))
                .toList();

        String orderId = UUID.randomUUID().toString();
        Order order = new Order(orderId, request.customerId(), items);
        orderRepository.save(order);

        // FIX: Order + OrderSaga written in one @Transactional.
        // The saga row is the durable record that something needs to happen for this order.
        // It survives JVM restarts. SagaRecoveryJob reads it and resumes the saga.
        OrderSaga saga = new OrderSaga(UUID.randomUUID().toString(), orderId);
        sagaRepository.save(saga);

        // Start the saga outside the @Transactional scope by calling the orchestrator
        // in its own REQUIRES_NEW transaction. This ensures the above commit is visible
        // before the first command is sent.
        orchestrator.start(saga);

        return order;
    }

    public Optional<Order> findById(String orderId) {
        return orderRepository.findById(orderId);
    }
}
