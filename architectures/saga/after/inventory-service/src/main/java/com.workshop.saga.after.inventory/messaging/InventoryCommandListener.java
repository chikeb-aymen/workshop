package com.workshop.saga.after.inventory.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.workshop.saga.after.inventory.domain.StockReservation;
import com.workshop.saga.after.inventory.domain.StockReservationRepository;
import com.workshop.saga.after.inventory.idempotency.ProcessedCommand;
import com.workshop.saga.after.inventory.idempotency.ProcessedCommandRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Handles ReserveStock and ReleaseStock commands from the orchestrator.
 *
 * Idempotency (FIX for before/ problem "double charge on retry"):
 *   Every command is keyed by (sagaId + commandType). If the orchestrator re-sends
 *   a command after a JVM crash, the duplicate is detected and skipped — no double
 *   reservation, no double release. The reply is still sent so the orchestrator
 *   can advance the saga state machine.
 *
 * Atomicity of business action + idempotency mark:
 *   processedCommandRepo.save() is written in the SAME @Transactional as the
 *   stock_reservations write. If the DB rolls back (e.g. constraint violation),
 *   the idempotency row also rolls back — the command will be retried correctly
 *   with no phantom idempotency record blocking the retry.
 *
 * Simulated out-of-stock:
 *   Use skuId "tok_no_stock" in any item to trigger STOCK_UNAVAILABLE and demonstrate
 *   the direct-cancel path (no compensation needed — nothing was charged yet).
 */
@Component
public class InventoryCommandListener {

    private static final Logger log = LoggerFactory.getLogger(InventoryCommandListener.class);

    private final StockReservationRepository reservationRepo;
    private final ProcessedCommandRepository processedCommandRepo;
    private final RabbitTemplate             rabbitTemplate;
    private final ObjectMapper               objectMapper;

    public InventoryCommandListener(StockReservationRepository reservationRepo,
                                    ProcessedCommandRepository processedCommandRepo,
                                    RabbitTemplate rabbitTemplate,
                                    ObjectMapper objectMapper) {
        this.reservationRepo     = reservationRepo;
        this.processedCommandRepo = processedCommandRepo;
        this.rabbitTemplate      = rabbitTemplate;
        this.objectMapper        = objectMapper;
    }

    @SuppressWarnings("unchecked")
    @RabbitListener(queues = "inventory.commands")
    @Transactional
    public void handle(Message message) throws Exception {
        Map<String, Object> body = objectMapper.readValue(message.getBody(), Map.class);
        String sagaId  = (String) body.get("sagaId");
        String orderId = (String) body.get("orderId");
        List<Map<String, Object>> items = (List<Map<String, Object>>) body.get("items");

        // Presence of the "items" field distinguishes ReserveStock from ReleaseStock.
        if (items != null) {
            handleReserve(sagaId, orderId, items);
        } else {
            handleRelease(sagaId, orderId);
        }
    }

    private void handleReserve(String sagaId, String orderId,
                                List<Map<String, Object>> items) {
        // Idempotency guard: command already processed — skip business logic, re-send reply.
        if (processedCommandRepo.existsBySagaIdAndCommandType(sagaId, "RESERVE_STOCK")) {
            log.info("[SKIP] Duplicate RESERVE_STOCK sagaId={}", sagaId);
            reply(sagaId, "STOCK_RESERVED");
            return;
        }

        // Simulated out-of-stock: skuId "tok_no_stock" triggers the compensation path.
        boolean outOfStock = items.stream()
                .anyMatch(i -> "tok_no_stock".equals(i.get("skuId")));

        if (outOfStock) {
            log.info("[UNAVAILABLE] Out of stock sagaId={} orderId={}", sagaId, orderId);
            reply(sagaId, "STOCK_UNAVAILABLE");
            return;
        }

        // Business action: one reservation row per line item.
        items.forEach(item -> reservationRepo.save(new StockReservation(
                sagaId,
                orderId,
                (String) item.get("skuId"),
                ((Number) item.get("quantity")).intValue()
        )));

        // Idempotency mark written in the SAME @Transactional as the reservations above.
        processedCommandRepo.save(new ProcessedCommand(sagaId, "RESERVE_STOCK"));

        log.info("[RESERVED] sagaId={} orderId={} itemCount={}", sagaId, orderId, items.size());
        reply(sagaId, "STOCK_RESERVED");
    }

    private void handleRelease(String sagaId, String orderId) {
        // Idempotency guard: release already processed — skip, re-send reply.
        if (processedCommandRepo.existsBySagaIdAndCommandType(sagaId, "RELEASE_STOCK")) {
            log.info("[SKIP] Duplicate RELEASE_STOCK sagaId={}", sagaId);
            reply(sagaId, "STOCK_RELEASED");
            return;
        }

        // FIX for before/ "compensation that silently fails":
        // This is now a named, persisted, retryable step — not a catch block.
        // If this method throws, the message is retried (or goes to DLQ).
        // The orchestrator is in RELEASING_STOCK state and SagaRecoveryJob
        // will re-send this command on the next restart.
        reservationRepo.deleteByOrderId(orderId);
        processedCommandRepo.save(new ProcessedCommand(sagaId, "RELEASE_STOCK"));

        log.info("[RELEASED] sagaId={} orderId={}", sagaId, orderId);
        reply(sagaId, "STOCK_RELEASED");
    }

    private void reply(String sagaId, String replyType) {
        rabbitTemplate.convertAndSend(
                "saga.replies", "saga.reply",
                Map.of("sagaId", sagaId, "replyType", replyType, "chargeId", "")
        );
    }
}
