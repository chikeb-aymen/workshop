package com.workshop.saga.after.payment.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.workshop.saga.after.payment.domain.Payment;
import com.workshop.saga.after.payment.domain.PaymentRepository;
import com.workshop.saga.after.payment.idempotency.ProcessedCommand;
import com.workshop.saga.after.payment.idempotency.ProcessedCommandRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Handles ChargeCard commands from the orchestrator.
 *
 * Idempotency (FIX for before/ problem "double charge on retry"):
 *   Keyed by (sagaId + CHARGE_CARD). If the orchestrator re-sends this command
 *   after a crash, the existing Payment row is found and the same chargeId is
 *   returned. The customer is charged exactly once regardless of how many times
 *   the command is delivered.
 *
 * Simulated failure path:
 *   Any order with totalAmount > 999 is declined. This triggers the compensation
 *   path in the orchestrator: COMPENSATING → RELEASING_STOCK → CANCELLED.
 *   Use it to observe the full compensation flow in the logs.
 *
 * Atomicity of business action + idempotency mark:
 *   Payment row + ProcessedCommand row are written in the SAME @Transactional.
 *   If the DB rolls back, neither row exists — the command will be retried correctly.
 */
@Component
public class PaymentCommandListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentCommandListener.class);

    private final PaymentRepository          paymentRepo;
    private final ProcessedCommandRepository processedCommandRepo;
    private final RabbitTemplate             rabbitTemplate;
    private final ObjectMapper               objectMapper;

    public PaymentCommandListener(PaymentRepository paymentRepo,
                                  ProcessedCommandRepository processedCommandRepo,
                                  RabbitTemplate rabbitTemplate,
                                  ObjectMapper objectMapper) {
        this.paymentRepo         = paymentRepo;
        this.processedCommandRepo = processedCommandRepo;
        this.rabbitTemplate      = rabbitTemplate;
        this.objectMapper        = objectMapper;
    }

    @SuppressWarnings("unchecked")
    @RabbitListener(queues = "payment.commands")
    @Transactional
    public void handle(Message message) throws Exception {
        Map<String, Object> body = objectMapper.readValue(message.getBody(), Map.class);
        String     sagaId  = (String) body.get("sagaId");
        String     orderId = (String) body.get("orderId");
        BigDecimal amount  = new BigDecimal(body.get("amount").toString());

        // Idempotency guard: command already processed — skip charge, re-send reply with same chargeId.
        if (processedCommandRepo.existsBySagaIdAndCommandType(sagaId, "CHARGE_CARD")) {
            log.info("[SKIP] Duplicate CHARGE_CARD sagaId={}", sagaId);
            paymentRepo.findBySagaId(sagaId)
                    .ifPresent(p -> reply(sagaId, "PAYMENT_CHARGED", p.getChargeId()));
            return;
        }

        // Simulated decline: amount > 999 triggers PAYMENT_FAILED → compensation path.
        if (amount.compareTo(new BigDecimal("999")) > 0) {
            log.info("[DECLINED] Payment declined sagaId={} amount={}", sagaId, amount);
            reply(sagaId, "PAYMENT_FAILED", null);
            return;
        }

        String chargeId = "ch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        paymentRepo.save(new Payment(sagaId, orderId, amount, chargeId));
        processedCommandRepo.save(new ProcessedCommand(sagaId, "CHARGE_CARD"));

        log.info("[CHARGED] sagaId={} orderId={} amount={} chargeId={}", sagaId, orderId, amount, chargeId);
        reply(sagaId, "PAYMENT_CHARGED", chargeId);
    }

    private void reply(String sagaId, String replyType, String chargeId) {
        rabbitTemplate.convertAndSend(
                "saga.replies", "saga.reply",
                Map.of("sagaId", sagaId,
                       "replyType", replyType,
                       "chargeId", chargeId != null ? chargeId : "")
        );
    }
}
