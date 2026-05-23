# Problem: E-Commerce Order Placement — Partial Failure & No Compensation

###### (👀 don't cheat if you want to learn), take your time to think.

You are on the **orders team** at an e-commerce platform. Placing an order involves three steps that
must all succeed together or all be undone:

1. **Create the order** → persisted to `orders` DB with status `PENDING`.
2. **Reserve stock** → `InventoryService` holds the requested units so they cannot be sold to another customer.
3. **Charge the customer** → `PaymentService` processes the card and returns a charge ID.

If every step succeeds, the order moves to `CONFIRMED`. The customer gets a confirmation and the warehouse
starts picking.

---

## Current state (the `before/` problem)

`OrderService.placeOrder()` performs all three steps **synchronously and sequentially** via HTTP calls.
Error handling is written by hand with `try/catch` blocks that attempt to "undo" prior steps on failure.

With **3 000 orders per day**, engineering is seeing a growing set of production incidents:

- **Stuck stock reservations (daily):** PaymentService rejects cards for insufficient funds, is a normal event.
  But the inventory reservation made two lines earlier is never released. `InventoryService` reports units as
  reserved even though no order will ever use them. After 48 hours the warehouse team notices the mismatch and
  runs a manual SQL script. This happens every day.

- **Double charges after client retry (weekly):** When `PaymentService` is slow (>5 s), the API gateway
  times out and retries the `POST /api/orders` request. `OrderService` receives two identical requests and
  creates two orders, reserves stock twice, and charges the customer's card twice. There is no idempotency key
  anywhere in the flow.

- **Compensation that silently fails (twice this month):** The `catch` block for a failed payment calls
  `inventoryClient.releaseStock()` to undo the reservation. When `InventoryService` itself is degraded,
  `releaseStock()` throws an exception. The outer `catch` block swallows it and logs a WARN. The result:
  stock is reserved, no payment was taken, and no alert fires. The inconsistency is discovered by a
  customer complaint the next morning.

- **Order stuck in PENDING forever:** The JVM process is OOM-killed after `reserveStock()` succeeds and
  `chargeCard()` is in-flight. The charge may or may not have gone through on the payment provider's side.
  The order is in the DB with status `PENDING`. No retry logic exists. It stays `PENDING` until
  a support agent manually investigates, typically after the customer calls to complain.

- **No visibility into which step failed:** When support receives a complaint ("I was charged but my order
  never confirmed"), engineering must query three separate databases across two services and correlate logs
  by timestamp. There is no single record of what happened to order `abc-123` at 14:32:07.

---

## Your design constraints

- **Partial failure must leave the system consistent.** A failed payment must release the stock reservation.
  A failed stock reservation must cancel the order. There must be no case where one step is done and its
  undo never runs.
- **Compensation must itself be retryable and observable.** If `releaseStock()` fails, it must be retried
  automatically not swallowed. Ops must be able to see any stuck compensation.
- **No distributed transactions.** 2PC (2 Phase Commit) across `OrderService`, `InventoryService`, and `PaymentService`
  databases is off the table.
- **The customer must not be charged twice.** Idempotency is required at every step.
- **Adding a `FraudCheckService` step must not require rewriting `OrderService`.**
- **Ops must be able to answer: "what state is order abc-123's saga in right now?"**

---

## What you deliver in this workshop

Design and implement a SAGA that:

1. Decomposes order placement into a sequence of local transactions, each committed independently.
2. Defines a named compensating transaction for every step that can fail.
3. Persists SAGA state so that a JVM crash mid-flow does not lose progress.
4. Retries failed steps and compensations automatically — no silent swallowing.
5. Exposes a `GET /api/orders/{id}/saga` endpoint showing the current SAGA state for any order.
6. Handles duplicate `POST /api/orders` requests — a retry must not create a second order or a second charge.

Study `before/` to understand the failure modes, then `after/` to see each design decision that resolves them.
Map every problem in `before/README.md` to the exact file and line in `after/` that fixes it.
