# Before: Synchronous Sequential Order Placement

## What you are looking at

`OrderServiceApplication` is a single Spring Boot service. When a customer places an order,
`OrderService.placeOrder()` calls `InventoryClient.reserveStock()` and `PaymentClient.chargeCard()`
**synchronously, in sequence, via HTTP**. Compensation is implemented by hand using nested `try/catch`
blocks that attempt to call the upstream service again to undo prior steps.

Start here: open `service/OrderService.java`. Every failure mode is annotated in the code.

---

## Smells to notice

### 1. No atomicity → partial failure leaves the system inconsistent

The three steps (create order, reserve stock, charge card) are **not atomic**. There is no mechanism
that guarantees all three succeed or all three are undone. If step 3 fails, step 2 must be manually
undone by the application code. If that undo also fails, the inconsistency is permanent until a human
intervenes. This is the root cause of all other problems below.

### 2. Compensation that can fail silently

The `catch` block for a failed payment calls `inventoryClient.releaseStock()` to undo the reservation.
This call can throw. The current code catches that exception, logs a `WARN`, and continues. The result
is that `releaseStock()` was attempted and failed stock remains reserved, no payment was taken, and
no alert fires. **A compensating action that is allowed to fail silently is not compensation - it is a
time bomb.**

### 3. No SAGA state → no recovery after a crash

If the JVM is killed after `reserveStock()` returns and before `chargeCard()` completes, there is no
record of what was done and what still needs to happen. The order is stuck in `PENDING` forever. There
is no retry mechanism. There is no way for the system to resume from where it left off. Every JVM
restart, rolling deployment, or OOM kill is a potential stuck saga.

### 4. No idempotency — retries create duplicate charges

There is no idempotency key on any of the three steps. If the API gateway retries `POST /api/orders`
due to a timeout, `OrderService` processes the request again: a second order is created, a second stock
reservation is made, and the customer's card is charged a second time. The payment provider may also
retry `chargeCard()` internally. Nothing in this service can detect or block a duplicate.

### 5. Adding a step means editing OrderService

If the product team adds a `FraudCheckService` step between stock reservation and payment, a developer
must open `OrderService`, add a new `try/catch` block, add a new client field, update the compensation
chain, and redeploy. The compensation logic grows with every new step and becomes progressively harder
to reason about.

### 6. No visibility into saga progress

There is no record of which step a given order is currently on. Support cannot answer "did order
`abc-123` reach the payment step?" without querying three separate databases and correlating logs
by timestamp. There is no `GET /api/orders/{id}/saga-state` endpoint. No dashboard. No audit trail.

---

## What to compare

After studying these problems, open `after/` and trace:

1. How each step became an independent local transaction with a named state.
2. How compensating transactions are persisted, retried, and observable — not fire-and-forget.
3. How SAGA state is stored in the DB so a JVM restart resumes from the correct step.
4. How every problem above is resolved by a specific design decision in the after code.

The goal is not just to see "it works differently", it is to be able to name **which file and which
line** fixes each specific problem you found here.