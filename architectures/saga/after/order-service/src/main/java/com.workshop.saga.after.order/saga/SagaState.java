package com.workshop.saga.after.order.saga;

/**
 * Every state in the SAGA lifecycle.
 *
 * The "...ING" states (RESERVING_STOCK, CHARGING_PAYMENT, RELEASING_STOCK) mean:
 * "a command was sent and we are waiting for a reply."
 * If the JVM crashes while in any of these states, SagaRecoveryJob re-sends the command.
 * The participant services are idempotent — re-delivery is safe.
 *
 * Terminal states: COMPLETED, CANCELLED.
 * SagaRecoveryJob ignores sagas already in a terminal state.
 */
public enum SagaState {

    STARTED,           // order + saga row created, no command sent yet

    RESERVING_STOCK,   // ReserveStockCommand sent, waiting for reply
    STOCK_RESERVED,    // StockReservedReply received

    CHARGING_PAYMENT,  // ChargeCardCommand sent, waiting for reply

    COMPENSATING,      // PaymentFailedReply received, preparing to compensate
    RELEASING_STOCK,   // ReleaseStockCommand sent, waiting for reply

    COMPLETED,         // PaymentChargedReply received — terminal
    CANCELLED          // StockUnavailableReply or StockReleasedReply — terminal

}
