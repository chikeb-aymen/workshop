package com.workshop.saga.after.order.saga;

import com.workshop.saga.after.order.domain.Order;
import com.workshop.saga.after.order.domain.OrderRepository;
import com.workshop.saga.after.order.messaging.commands.ChargeCardCommand;
import com.workshop.saga.after.order.messaging.commands.ReleaseStockCommand;
import com.workshop.saga.after.order.messaging.commands.ReserveStockCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * The SAGA state machine. Owns all state transitions and all command sends.
 *
 * Critical invariant — write before send:
 *   Every method updates the saga state in the DB BEFORE sending the RabbitMQ command.
 *   If the JVM is killed after the DB write but before the send, SagaRecoveryJob
 *   finds the saga in the "...ING" state and re-sends the command.
 *   If the JVM is killed after the send but before the DB write, the saga is in
 *   the previous state and recovery re-sends — participants are idempotent, so
 *   receiving the command twice is safe.
 *
 * This class does NOT contain business logic. It routes between states and sends
 * commands. Business logic (e.g. "is this order fraudulent?") belongs in the
 * participant services.
 */
@Service
public class OrderSagaOrchestrator {

    private static final Logger LOGGER = LoggerFactory.getLogger(OrderSagaOrchestrator.class);

    private final OrderSagaRepository sagaRepository;
    private final OrderRepository orderRepository;
    private final RabbitTemplate rabbitTemplate;

    public OrderSagaOrchestrator(OrderSagaRepository sagaRepository,
                                 OrderRepository orderRepository,
                                 RabbitTemplate rabbitTemplate) {
        this.sagaRepository = sagaRepository;
        this.orderRepository = orderRepository;
        this.rabbitTemplate = rabbitTemplate;
    }

    // Called immediately after the Order + OrderSaga are created (state = STARTED).
    @Transactional
    public void start(OrderSaga saga) {
        Order order = orderRepository.findById(saga.getOrderId()).orElseThrow();

        // FIX: write state BEFORE sending the command.
        // If the send fails, the saga is in RESERVING_STOCK and recovery re-sends.
        saga.transitionTo(SagaState.RESERVING_STOCK);
        sagaRepository.save(saga);

        List<ReserveStockCommand.ItemDto> items = order.getItems().stream()
                .map(i -> new ReserveStockCommand.ItemDto(i.getSkuId(), i.getQuantity()))
                .toList();

        rabbitTemplate.convertAndSend(
                "saga.commands", "inventory.reserve",
                new ReserveStockCommand(saga.getSagaId(), order.getId(), items)
        );

        LOGGER.info("[SAGA] STARTED → RESERVING_STOCK sagaId={} orderId={}", saga.getSagaId(), order.getId());
    }

    // Called by SagaReplyListener when StockReservedReply is received.
    @Transactional
    public void onStockReserved(OrderSaga saga) {
        Order order = orderRepository.findById(saga.getOrderId()).orElseThrow();

        saga.transitionTo(SagaState.CHARGING_PAYMENT);
        sagaRepository.save(saga);

        rabbitTemplate.convertAndSend(
                "saga.commands", "payment.charge",
                new ChargeCardCommand(saga.getSagaId(), order.getId(), order.getTotalAmount())
        );

        LOGGER.info("[SAGA] STOCK_RESERVED → CHARGING_PAYMENT sagaId={} orderId={}", saga.getSagaId(), order.getId());
    }

    // Called by SagaReplyListener when PaymentFailedReply is received.
    @Transactional
    public void compensate(OrderSaga saga) {
        saga.transitionTo(SagaState.RELEASING_STOCK);
        sagaRepository.save(saga);

        rabbitTemplate.convertAndSend(
                "saga.commands", "inventory.release",
                new ReleaseStockCommand(saga.getSagaId(), saga.getOrderId())
        );

        LOGGER.info("[SAGA] COMPENSATING → RELEASING_STOCK sagaId={} orderId={}", saga.getSagaId(), saga.getOrderId());
    }

    // Called by SagaRecoveryJob for sagas stuck in any "...ING" state after a JVM restart.
    // Re-sends the appropriate command. Participants are idempotent — re-delivery is safe.
    @Transactional
    public void retry(OrderSaga saga) {
        LOGGER.warn("[SAGA] Recovery re-sending command for sagaId={} state={}", saga.getSagaId(), saga.getState());

        switch (saga.getState()) {
            case RESERVING_STOCK -> start(saga);
            case CHARGING_PAYMENT -> onStockReserved(saga);
            case RELEASING_STOCK -> compensate(saga);
            default ->
                    LOGGER.warn("[SAGA] Recovery skipping non-retryable state={} sagaId={}", saga.getState(), saga.getSagaId());
        }
    }
}