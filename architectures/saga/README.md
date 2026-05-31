# SAGA Pattern

###### Category: Architectures / Distributed Transactions / Data Consistency

## 1. Intent

Coordinate a multi-step business operation that spans **multiple independent services**, each with
its own database, without using a distributed transaction. The mechanism: decompose the operation
into a sequence of **local transactions**, each committed independently by its owning service. For
every local transaction, define a **compensating transaction** that logically undoes it. If any step
fails, the saga executes the compensating transactions in reverse order, restoring the system to a
consistent state. The saga guarantees that the system is always eventually consistent **either** all
steps complete, or all completed steps are compensated.

---

## 2. The Real Pain

Your `OrderService.placeOrder()` makes three sequential HTTP calls inside a single method: it saves
the order, calls `InventoryService.reserveStock()`, and then calls `PaymentService.chargeCard()`.
Error handling is implemented with nested `try/catch` blocks that attempt to undo prior steps on
failure. In production, this model fails in multiple silent ways:

- **Stuck stock reservations (daily):** PaymentService declines a card — a completely normal event.
  The inventory reservation made two lines earlier is never released. `InventoryService` holds those
  units as reserved indefinitely. The warehouse notices the mismatch 48 hours later and runs a
  manual SQL script to fix it. This happens every single day.

- **Compensation that silently fails:** The `catch` block for a failed payment calls
  `inventoryClient.releaseStock()` to undo the reservation. When `InventoryService` itself is
  degraded at that exact moment, `releaseStock()` throws. The outer `catch` swallows the exception
  and logs a WARN. Result: stock is reserved, no payment was taken, no alert fires. The
  inconsistency is discovered via a customer complaint the next morning.

- **Order stuck in PENDING forever:** The JVM process is OOM-killed after `reserveStock()` succeeds
  and `chargeCard()` is in-flight. The order exists in the database with status `PENDING`. There
  is no retry mechanism. No process will ever move it forward or back. It stays `PENDING` until
  a support agent manually investigates.

- **Double charge on retry:** When `PaymentService` is slow (>5 s), the API gateway times out and
  retries `POST /api/orders`. `OrderService` processes the request again: a second order is created,
  stock is reserved twice, and the customer's card is charged twice. There is no idempotency key
  anywhere in the flow.

- **No visibility:** When support receives a complaint ("I was charged but my order never
  confirmed"), engineering must query three separate databases and correlate logs by timestamp.
  There is no record of what happened to order `abc-123` at 14:32:07.

You cannot fix these problems by reordering lines of code. They are structural. Each one requires
a fundamentally different approach to how distributed operations are coordinated.

---

## 3. Core Idea (in one breath)

Replace the single distributed operation (which does not exist across service boundaries) with a
sequence of local transactions and an explicit compensating transaction for every step that can
fail.

---

## 4. Key Components

| Component | Role |
|---|---|
| **SAGA** | The named, persisted instance of a multi-step business operation. Tracks which step was last completed and what the current state is. Survives JVM restarts. |
| **Local Transaction** | A single step in the SAGA. Owned entirely by one service. Committed to that service's own database. Atomic within its own DB boundary, not across services. |
| **Compensating Transaction** | A forward action that logically undoes a prior local transaction. Not a database rollback. A new write that restores the prior state (e.g. "release stock" undoes "reserve stock"). |
| **Orchestrator** | The component that holds the SAGA state machine. Tells each service what to do, in what order. Tracks the current state in a DB row. Issues compensations when steps fail. *(Orchestration style.)* |
| **Participant** | An independent service that executes one step of the SAGA (reserve, charge, release). Receives commands, performs local work, sends a reply. Has no knowledge of the overall SAGA flow. |
| **SAGA State** | A persisted DB row recording the current step of the SAGA instance. The single source of truth for "where is this operation right now?" Enables crash recovery. |
| **Idempotency Guard** | A `processed_commands` table in each participant keyed by `(sagaId, commandType)`. Ensures that re-delivering a command (after a JVM crash or network retry) does not double-process the step. |

---

## 5. Applicability — when to reach for it

**Use when:**
- A business operation spans multiple services, each with its own database.
- Partial failure must leave the system consistent — you cannot accept stock reserved with no
  corresponding payment, or a charge with no order.
- You cannot use a distributed transaction (2PC is off the table for operational or latency
  reasons).
- You need compensation to be retryable and observable — not a silent `try/catch`.
- You need to answer "what state is this operation in right now?" at any moment.

**Avoid or complement when:**
- All the data lives in the same database — use a local `@Transactional` instead. SAGA adds
  complexity only justified by cross-service, cross-database boundaries.
- The operation is read-only — SAGA is for writes that need compensation. Reads never need it.
- The flow has only 2 services and will never grow — a simple synchronous call with proper error
  handling and idempotency may be simpler and sufficient.
- Strong real-time consistency is non-negotiable (banking core ledgers, medical records) —
  consider event sourcing or Kafka transactional producers instead.

---

## 6. Consequences

### Benefits
- **True consistency without 2PC.** Each service commits only to its own database. The saga
  coordinates eventual consistency without distributed locks or cross-service transactions.
- **Crash recovery by design.** Because saga state is persisted before each command is sent,
  a JVM crash at any point leaves the saga in a known, resumable state. `SagaRecoveryJob` reads
  it on restart and continues from the last confirmed step.
- **Compensation is explicit and retryable.** Compensating transactions are named, persisted, and
  retried — not hidden in `catch` blocks that can fail silently. If `releaseStock()` fails, the
  saga is in `RELEASING_STOCK` state and recovery re-sends the command.
- **Full visibility.** The `order_sagas` table is a live record of every SAGA instance and its
  current state. `GET /api/orders/{id}/saga` answers any support query instantly.
- **Independent participant services.** Each participant (InventoryService, PaymentService) has
  zero knowledge of the overall SAGA flow. Adding a `FraudCheckService` step requires adding one
  state, one command, and one case in the orchestrator — no changes to existing participants.
- **Idempotent by construction.** Because participants guard with `processed_commands`, re-sending
  any command after a crash is always safe. The business action runs exactly once; the command
  delivery is at-least-once.

### Liabilities / sharp edges
###### (take in consideration)
- **Eventual consistency — not isolation.** Between saga steps, inconsistent state is temporarily
  visible. Another request can observe an order in `PENDING` with stock already reserved but no
  payment yet. This is a conscious trade-off, not a bug to fix.
- **Compensation is not a rollback.** Some actions cannot be perfectly undone. A sent email cannot
  be unsent. A card charge takes seconds to reverse. Design your compensation actions with this
  reality in mind — they restore business consistency, not database state.
- **The orchestrator is a critical dependency.** If the orchestrator (order-service) is down, no
  new SAGAs start and in-flight SAGAs pause. Design for this: health checks, failover, recovery
  on restart.
- **At-least-once delivery — never exactly-once.** Brokers re-deliver messages after crashes.
  Participant idempotency guards are not optional — they are as mandatory as the saga itself.
- **Schema evolution requires discipline.** Commands and replies are a contract between services.
  Adding or renaming fields without a versioning strategy breaks participants silently.
- **Debugging requires correlation.** A failed saga touches 3 services across 5+ message hops.
  Tracing it requires a `sagaId` (or `correlationId`) present in every log line across every
  service. Without it, root cause analysis means correlating logs by timestamp across three
  databases — the same pain as the `before/`.

---

## 7. Principles that every SAGA implementation must resolve

These are not optional extras. Each represents a failure mode you will hit in production.

| # | Principle | What goes wrong without it | How it is resolved in `after/` |
|---|---|---|---|
| 1 | **Write-before-send** | JVM killed after command sent but SAGA state not yet written → on restart, saga re-sends from wrong step | `OrderSagaOrchestrator` updates the DB state **before** calling `rabbitTemplate.convertAndSend()` |
| 2 | **Persisted SAGA state** | JVM crash → operation stuck forever, no recovery possible | `order_sagas` table. `SagaRecoveryJob` finds non-terminal sagas on startup and re-sends the appropriate command |
| 3 | **Named compensating transactions** | Failed step leaves state dirty with no automatic undo | Every step has a paired compensation (`reserve` ↔ `release`, `charge` ↔ `refund`). Compensation is a state in the state machine, not a `catch` block |
| 4 | **Participant idempotency** | Re-delivered command after crash → double reservation, double charge | `processed_commands` table per service keyed by `(sagaId, commandType)`. Checked before acting, inserted in the same `@Transactional` as the business write |
| 5 | **SAGA observability** | Support cannot answer "what happened to order abc-123?" | `GET /api/orders/{id}/saga` returns current SAGA state. `sagaId` in every log line across all services |
| 6 | **Compensation is retryable** | `releaseStock()` fails → silent WARN → stock stuck forever | Compensation is a persisted state (`RELEASING_STOCK`). If the command send fails, `SagaRecoveryJob` re-sends it on next restart |
| 7 | **Terminal state detection** | Recovery re-processes completed sagas on every restart | `SagaRecoveryJob` skips sagas in `COMPLETED` or `CANCELLED` state. Terminal transitions are permanent |
| 8 | **Pivot transaction awareness** | System tries to compensate a step that cannot be reversed | The pivot in this workshop is the payment charge. After `PAYMENT_CHARGED`, compensation would require a refund — a new business action, not an undo |

---

## 8. Choreography vs Orchestration

SAGA can be implemented in two fundamentally different coordination styles. Knowing both is required
before choosing one.

### Choreography — no central coordinator

Each service reacts to events on the bus. No one is in charge. The flow emerges from the reactions.

```mermaid
sequenceDiagram
    participant C  as Customer
    participant OS as OrderService
    participant B  as Event Bus
    participant IS as InventoryService
    participant PS as PaymentService

    C->>OS: POST /api/orders
    OS->>B: emit OrderCreated
    B->>IS: OrderCreated → reserve stock
    IS->>B: emit StockReserved
    B->>PS: StockReserved → charge card
    PS->>B: emit PaymentProcessed
    B->>OS: PaymentProcessed → CONFIRMED ✅
```

**Compensation path (payment fails):**
```mermaid
sequenceDiagram
    participant B  as Event Bus
    participant PS as PaymentService
    participant IS as InventoryService
    participant OS as OrderService

    PS->>B: emit PaymentFailed ❌
    B->>IS: PaymentFailed → release stock
    IS->>B: emit StockReleased
    B->>OS: StockReleased → CANCELLED
```

**Use choreography when:** the flow has 2–3 services, no conditional branches, and loose team
coupling is the primary constraint.

**Sharp edge:** once the flow exceeds 3 services, the event graph becomes impossible to reason
about without a whiteboard and every service's log open simultaneously. There is no single place
to answer "what state is order abc-123's saga in right now?"

---

### Orchestration — central coordinator owns the script

A dedicated orchestrator explicitly sends commands to each service, in order, and issues
compensations. This is what this `after/` implements.

```mermaid
sequenceDiagram
    participant ORC as Orchestrator
    participant IS  as InventoryService
    participant PS  as PaymentService

    ORC->>ORC: state → RESERVING_STOCK (DB write)
    ORC->>IS: cmd ReserveStock
    IS-->>ORC: reply StockReserved ✅
    ORC->>ORC: state → CHARGING_PAYMENT (DB write)
    ORC->>PS: cmd ChargeCard
    PS-->>ORC: reply PaymentFailed ❌
    ORC->>ORC: state → RELEASING_STOCK (DB write)
    ORC->>IS: cmd ReleaseStock
    IS-->>ORC: reply StockReleased ✅
    ORC->>ORC: state → CANCELLED
```

**Use orchestration when:** the flow has 4+ services, conditional branches exist, you need a
queryable audit trail, or teams change the flow frequently.

| Dimension | Choreography | Orchestration |
|---|---|---|
| Where is the flow defined? | Across all services | In the orchestrator |
| Where is the current state? | Nowhere — reconstructed from events | `order_sagas` table |
| Adding a new step | Every affected service changes | One case in the orchestrator |
| Debugging a failure | Reconstruct events across N logs | Query `order_sagas` by `orderId` |
| Central point of failure | None | Orchestrator service |

---

## 9. Mapping to this workshop

| Folder | What to study |
|---|---|
| `before/` | `OrderService.java` — synchronous sequential calls with broken `try/catch` compensation. Read every annotated failure mode. |
| `after/` | Orchestrated SAGA: `order-service` (orchestrator), `inventory-service` (participant A), `payment-service` (participant B). |
| `after/order-service/saga/` | `OrderSaga.java`, `SagaState.java`, `OrderSagaOrchestrator.java`, `SagaRecoveryJob.java` — the full state machine. |
| `after/order-service/messaging/` | `SagaReplyListener.java` — how replies drive state transitions. |
| `after/inventory-service/messaging/` | `InventoryCommandListener.java` — idempotency guard + compensation handling. |
| `after/payment-service/messaging/` | `PaymentCommandListener.java` — idempotency guard + simulated failure path. |
| `diagram/` | Full Mermaid diagrams: happy path, compensation path, state machine lifecycle, JVM crash recovery. |
| `exercise/` | Hands-on exercises covering: adding a step, triggering compensation, crash recovery, idempotency proof. |

---

## 10. Where you meet SAGA in the wild

- **Amazon order fulfillment.** An order crosses Order Management, Inventory, Payment, Shipping,
  and Notification — each an independent system. A failed payment after inventory reservation
  triggers a SAGA compensation that releases the reserved stock.
- **Uber ride booking.** Create trip → match driver → pre-authorize payment → notify both parties.
  If driver matching fails, the pre-auth hold is released. If pre-auth fails, the driver match is
  released. Each step has a defined compensation.
- **Stripe payout flow.** Move funds from Stripe's ledger → initiate bank transfer → update
  merchant account → write compliance records. If the bank transfer fails, each prior step is
  compensated. Stripe uses idempotency keys at every step.
- **Airline travel packages.** Book flight + hotel + car in one customer operation. If the car
  rental system is unavailable, the flight and hotel reservations are cancelled and payment is
  refunded. This was one of the original motivators for the 1987 SAGA paper.
- **Axon Framework / Eventuate Tram.** Both are production SAGA frameworks for Java/Spring. They
  provide the orchestrator infrastructure, state persistence, and message routing so teams can
  focus on business logic rather than the plumbing.

---

## 11. Problem statement

See **`problem.md`** for the workshop scenario. Read it before diving into `before/` and `after/`.
