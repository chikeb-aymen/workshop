package com.workshop.saga.after.order.messaging.replies;

/**
 * The single reply type sent by all participant services back to the orchestrator.
 *
 * Using one shared type with a discriminator field (replyType) avoids class-name
 * coupling between the participant services and the orchestrator. No service needs
 * to import classes from another service's package.
 *
 * replyType values:
 *   STOCK_RESERVED      — inventory reserved successfully
 *   STOCK_UNAVAILABLE   — not enough stock; order cannot proceed
 *   STOCK_RELEASED      — stock reservation released (compensation done)
 *   PAYMENT_CHARGED     — card charged successfully; chargeId carries the charge reference
 *   PAYMENT_FAILED      — card declined or payment provider error
 */
public record SagaReply(
        String sagaId,
        String replyType,
        String chargeId   // only populated for PAYMENT_CHARGED; null otherwise
) {}
