package com.workshop.saga.after.order.messaging;

import com.workshop.saga.after.order.domain.Order;
import com.workshop.saga.after.order.domain.OrderRepository;
import com.workshop.saga.after.order.messaging.replies.SagaReply;
import com.workshop.saga.after.order.saga.OrderSaga;
import com.workshop.saga.after.order.saga.OrderSagaOrchestrator;
import com.workshop.saga.after.order.saga.OrderSagaRepository;
import com.workshop.saga.after.order.saga.SagaState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Receives all replies from participant services and advances the SAGA state machine.
 *
 * Pattern: receive reply → update saga state in DB → call orchestrator for the next step.
 * Idempotency: if this listener crashes after updating state but before the orchestrator
 * sends the next command, SagaRecoveryJob re-runs the orchestrator on the saved state.
 */
@Component
public class SagaReplyListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(SagaReplyListener.class);

    private final OrderSagaRepository   sagaRepository;
    private final OrderRepository       orderRepository;
    private final OrderSagaOrchestrator orchestrator;

    public SagaReplyListener(OrderSagaRepository sagaRepository,
                             OrderRepository orderRepository,
                             OrderSagaOrchestrator orchestrator) {
        this.sagaRepository  = sagaRepository;
        this.orderRepository = orderRepository;
        this.orchestrator    = orchestrator;
    }

    @RabbitListener(queues = "order.saga.replies")
    @Transactional
    public void onReply(SagaReply reply) {
        LOGGER.info("[REPLY] sagaId={} replyType={}", reply.sagaId(), reply.replyType());

        OrderSaga saga = sagaRepository.findById(reply.sagaId())
                .orElseThrow(() -> new IllegalStateException("Unknown sagaId: " + reply.sagaId()));

        switch (reply.replyType()) {

            case "STOCK_RESERVED" -> {
                saga.transitionTo(SagaState.STOCK_RESERVED);
                sagaRepository.save(saga);
                orchestrator.onStockReserved(saga);
            }

            case "STOCK_UNAVAILABLE" -> {
                saga.transitionTo(SagaState.CANCELLED);
                sagaRepository.save(saga);
                cancelOrder(saga.getOrderId());
                LOGGER.info("[SAGA] CANCELLED — stock unavailable sagaId={}", saga.getSagaId());
            }

            case "PAYMENT_CHARGED" -> {
                saga.transitionTo(SagaState.COMPLETED);
                saga.setChargeId(reply.chargeId());
                sagaRepository.save(saga);
                confirmOrder(saga.getOrderId());
                LOGGER.info("[SAGA] COMPLETED sagaId={} chargeId={}", saga.getSagaId(), reply.chargeId());
            }

            case "PAYMENT_FAILED" -> {
                saga.transitionTo(SagaState.COMPENSATING);
                sagaRepository.save(saga);
                orchestrator.compensate(saga);
            }

            case "STOCK_RELEASED" -> {
                saga.transitionTo(SagaState.CANCELLED);
                sagaRepository.save(saga);
                cancelOrder(saga.getOrderId());
                LOGGER.info("[SAGA] CANCELLED — compensation complete sagaId={}", saga.getSagaId());
            }

            default -> LOGGER.error("[REPLY] Unknown replyType={} sagaId={}", reply.replyType(), reply.sagaId());
        }
    }

    private void confirmOrder(String orderId) {
        orderRepository.findById(orderId).ifPresent(order -> {
            order.setStatus("CONFIRMED");
            orderRepository.save(order);
        });
    }

    private void cancelOrder(String orderId) {
        orderRepository.findById(orderId).ifPresent(order -> {
            order.setStatus("CANCELLED");
            orderRepository.save(order);
        });
    }
}
