# Exercises - SAGA Pattern

---

## Exercise 1: Trace the happy path end-to-end

**Addresses:** understanding the full state machine lifecycle.

**Task:**
1. Start the system: `docker-compose up -d` in `after/`.
2. Place an order with a valid amount (< 999):
   ```bash
   curl -X POST http://localhost:8081/api/orders \
     -H "Content-Type: application/json" \
     -d '{"customerId":"cust-1","paymentToken":"tok_visa","items":[{"skuId":"SKU-42","quantity":2,"unitPrice":29.99}]}'
   ```
3. Note the `orderId` from the response.
4. Poll the SAGA state:
   ```bash
   curl http://localhost:8081/api/orders/{orderId}/saga
   ```
5. Confirm the state transitions in order: `STARTED → RESERVING_STOCK → STOCK_RESERVED → CHARGING_PAYMENT → COMPLETED`.
6. Query the inventory-service H2 console and confirm one row exists in `stock_reservations`.
7. Query the payment-service H2 console and confirm one row exists in `payments`.

**What to observe:** the `order_sagas` table is the single source of truth. Every step is visible without querying three databases.

---

## Exercise 2: Trigger the compensation path

**Addresses:** the before/ failure "stuck stock reservations" - now it is automatically undone.

**Task:**
1. Place an order with `totalAmount > 999` to trigger `PAYMENT_FAILED`:
   ```bash
   curl -X POST http://localhost:8081/api/orders \
     -H "Content-Type: application/json" \
     -d '{"customerId":"cust-1","paymentToken":"tok_visa","items":[{"skuId":"SKU-99","quantity":1,"unitPrice":1000.00}]}'
   ```
2. Watch all three service logs simultaneously: `docker-compose logs -f`.
3. Confirm the state transitions: `CHARGING_PAYMENT → COMPENSATING → RELEASING_STOCK → CANCELLED`.
4. Query the inventory-service DB: confirm `stock_reservations` has **zero** rows for this orderId.
5. Query the order-service DB: confirm `orders.status = CANCELLED`.

**Question to answer:** in the `before/`, this scenario left stock reserved forever. Which exact file and line in `after/` prevents that?

---

## Exercise 3: Prove idempotency

**Addresses:** the before/ failure "double charge on retry".

**Task:**
1. Place a successful order and note the `sagaId` from `GET /api/orders/{orderId}/saga`.
2. Open the RabbitMQ management UI at `http://localhost:15672`.
3. Navigate to `Queues → payment.commands → Get messages`.
4. Copy the message payload and re-publish it manually via `Publish message`.
5. Check payment-service logs: confirm `[SKIP] Duplicate CHARGE_CARD sagaId=...` was logged.
6. Query the payment-service DB: confirm `payments` has exactly **one** row for this sagaId.
7. Query the payment-service DB: confirm `processed_commands` has exactly **one** row for this sagaId.

**What to observe:** the idempotency guard fires on the second delivery. No second charge. The reply is still sent so the orchestrator is not stuck.

---

## Exercise 4: Simulate a JVM crash and observe recovery

**Addresses:** the before/ failure "order stuck in PENDING forever".

**Task:**
1. Add a `Thread.sleep(10_000)` in `InventoryCommandListener.handleReserve()` before the reply is sent.
2. Rebuild and start the system.
3. Place an order. The inventory-service will sleep 10 seconds before replying.
4. During that 10-second window, kill the order-service: `docker-compose stop order-service`.
5. Restart it: `docker-compose start order-service`.
6. Watch the order-service logs for: `[RECOVERY] Found 1 stuck saga(s). Re-sending commands.`
7. Confirm the saga advances to `COMPLETED` after recovery re-sends the command.

**Question to answer:** what does `SagaRecoveryJob` query to find stuck sagas? Why does it skip `COMPLETED` and `CANCELLED` sagas?

---

## Exercise 5: Add a FraudCheckService step

**Addresses:** the before/ failure "adding a step means editing OrderService".

**Task:** Add a fraud check between `STOCK_RESERVED` and `CHARGING_PAYMENT` without modifying `InventoryService` or `PaymentService`.

1. Add two new states to `SagaState.java`: `FRAUD_CHECKING` and `FRAUD_APPROVED`.
2. Create `FraudCheckCommand.java` (sagaId, orderId, totalAmount).
3. Add a binding for routing key `fraud.check` → a new queue `fraud.commands` in a new `FraudCheckService`.
4. In `OrderSagaOrchestrator`, replace `onStockReserved()` body: instead of sending `ChargeCardCommand`, send `FraudCheckCommand` and transition to `FRAUD_CHECKING`.
5. Add a new method `onFraudApproved()` that sends `ChargeCardCommand` and transitions to `CHARGING_PAYMENT`.
6. In `SagaReplyListener`, handle `FRAUD_APPROVED` reply → call `orchestrator.onFraudApproved(saga)`.
7. Implement `FraudCommandListener` in the new service: always approve, send reply `FRAUD_APPROVED`.

**Confirm:** inventory-service and payment-service are **unmodified**. The only change to the orchestrator is adding one state, one command type, and two method calls.

---

## Exercise 6: Handle a participant service that is temporarily down

**Addresses:** the before/ failure "compensation that silently fails".

**Task:**
1. Stop `inventory-service` before placing an order: `docker-compose stop inventory-service`.
2. Place an order - the orchestrator sends `ReserveStockCommand`.
3. Query `GET /api/orders/{orderId}/saga` - confirm state is `RESERVING_STOCK`.
4. The SAGA is paused, not failed. No exception propagates to the customer.
5. Start `inventory-service`: `docker-compose start inventory-service`.
6. Watch: the queued command is delivered and processed; the SAGA advances.

**Question to answer:** in the `before/`, a slow `InventoryService` blocked the HTTP response for the customer. What exactly prevents that in `after/`? Name the file and the key architectural decision.

---

## Stretch - Implement a timeout on stuck sagas

**Addresses:** the production concern of sagas stuck in "...ING" states for more than N minutes.

**Task:**
1. Add a `@Scheduled` job (e.g. every 60 seconds) that queries `order_sagas` for sagas whose `updatedAt` is older than 5 minutes and state is not terminal.
2. For each: log a `WARN` and call `orchestrator.retry(saga)` to re-send the stalled command.
3. Add a counter metric `saga.stalled.count` incremented each time a stalled saga is detected.
4. Write a test: pause `InventoryService`, place an order, wait 5+ minutes, confirm the scheduled job fires and `saga.stalled.count` is incremented.

**Why this matters:** `SagaRecoveryJob` only runs on startup. If a participant service goes down for 10 minutes mid-saga (without a JVM restart), the saga will be stuck until the next restart. The scheduled job fills that gap.
