# Diagrams — SAGA Pattern (Orchestration)

**Note:** All diagrams use **Mermaid** so they render in GitHub and common editors.

---

## 1. Happy path — full SAGA lifecycle

```mermaid
sequenceDiagram
    autonumber
    participant C   as Customer
    participant OS  as OrderService (Orchestrator)
    participant DB  as orders DB
    participant B   as RabbitMQ
    participant IS  as InventoryService
    participant PS  as PaymentService

    C->>OS: POST /api/orders
    OS->>DB: INSERT orders (PENDING) + INSERT order_sagas (STARTED)
    OS->>DB: UPDATE order_sagas → RESERVING_STOCK
    OS->>B: ReserveStockCommand → inventory.commands

    B->>IS: ReserveStockCommand
    IS->>IS: idempotency check → pass
    IS->>IS: INSERT stock_reservations + INSERT processed_commands
    IS->>B: SagaReply(STOCK_RESERVED) → order.saga.replies

    B->>OS: SagaReply(STOCK_RESERVED)
    OS->>DB: UPDATE order_sagas → STOCK_RESERVED
    OS->>DB: UPDATE order_sagas → CHARGING_PAYMENT
    OS->>B: ChargeCardCommand → payment.commands

    B->>PS: ChargeCardCommand
    PS->>PS: idempotency check → pass
    PS->>PS: INSERT payments + INSERT processed_commands
    PS->>B: SagaReply(PAYMENT_CHARGED, chargeId) → order.saga.replies

    B->>OS: SagaReply(PAYMENT_CHARGED)
    OS->>DB: UPDATE order_sagas → COMPLETED, chargeId stored
    OS->>DB: UPDATE orders → CONFIRMED
    OS-->>C: 201 Created
```

---

## 2. Compensation path — payment failure triggers stock release

```mermaid
sequenceDiagram
    autonumber
    participant OS  as OrderService (Orchestrator)
    participant DB  as orders DB
    participant B   as RabbitMQ
    participant IS  as InventoryService
    participant PS  as PaymentService

    OS->>B: ChargeCardCommand → payment.commands
    B->>PS: ChargeCardCommand
    PS->>PS: amount > 999 → DECLINED
    PS->>B: SagaReply(PAYMENT_FAILED) → order.saga.replies

    B->>OS: SagaReply(PAYMENT_FAILED)
    OS->>DB: UPDATE order_sagas → COMPENSATING
    OS->>DB: UPDATE order_sagas → RELEASING_STOCK
    OS->>B: ReleaseStockCommand → inventory.commands

    B->>IS: ReleaseStockCommand
    IS->>IS: idempotency check → pass
    IS->>IS: DELETE stock_reservations WHERE orderId = ?
    IS->>IS: INSERT processed_commands (RELEASE_STOCK)
    IS->>B: SagaReply(STOCK_RELEASED) → order.saga.replies

    B->>OS: SagaReply(STOCK_RELEASED)
    OS->>DB: UPDATE order_sagas → CANCELLED
    OS->>DB: UPDATE orders → CANCELLED
```

---

## 3. SAGA state machine

```mermaid
stateDiagram-v2
    [*] --> STARTED : placeOrder() — order + saga created

    STARTED --> RESERVING_STOCK : orchestrator.start()\nReserveStockCommand sent

    RESERVING_STOCK --> STOCK_RESERVED : reply STOCK_RESERVED
    RESERVING_STOCK --> CANCELLED : reply STOCK_UNAVAILABLE\n(no compensation needed)

    STOCK_RESERVED --> CHARGING_PAYMENT : orchestrator.onStockReserved()\nChargeCardCommand sent

    CHARGING_PAYMENT --> COMPLETED : reply PAYMENT_CHARGED ✅
    CHARGING_PAYMENT --> COMPENSATING : reply PAYMENT_FAILED

    COMPENSATING --> RELEASING_STOCK : orchestrator.compensate()\nReleaseStockCommand sent

    RELEASING_STOCK --> CANCELLED : reply STOCK_RELEASED

    COMPLETED --> [*]
    CANCELLED --> [*]
```

**The "...ING" states (RESERVING_STOCK, CHARGING_PAYMENT, RELEASING_STOCK) are the recovery anchors.**
If the JVM is killed while in any of these states, `SagaRecoveryJob` re-sends the appropriate command
on restart. Participants are idempotent — re-delivery is always safe.

---

## 4. JVM crash recovery flow

```mermaid
sequenceDiagram
    autonumber
    participant OS  as OrderService (JVM)
    participant DB  as orders DB
    participant B   as RabbitMQ
    participant IS  as InventoryService

    Note over OS: JVM killed here
    OS->>DB: UPDATE order_sagas → RESERVING_STOCK ✅ (written before crash)
    OS--xB: ReserveStockCommand  ❌ (never sent — JVM died)

    Note over OS: JVM restarts
    OS->>DB: SELECT * FROM order_sagas WHERE state NOT IN (COMPLETED, CANCELLED)
    DB-->>OS: saga { orderId, state=RESERVING_STOCK }
    OS->>DB: UPDATE order_sagas → RESERVING_STOCK (no-op, already there)
    OS->>B: ReserveStockCommand → inventory.commands  ← re-sent

    B->>IS: ReserveStockCommand
    IS->>IS: idempotency check → not found → process normally
    IS->>B: SagaReply(STOCK_RESERVED)
    Note over OS: SAGA continues from last confirmed state
```

---

## 5. Idempotency — duplicate command delivery

```mermaid
sequenceDiagram
    autonumber
    participant B  as RabbitMQ
    participant IS as InventoryService
    participant DB as inventory DB

    B->>IS: ReserveStockCommand (first delivery)
    IS->>DB: existsBySagaIdAndCommandType(sagaId, RESERVE_STOCK) → false
    IS->>DB: INSERT stock_reservations + INSERT processed_commands
    IS->>B: SagaReply(STOCK_RESERVED)

    Note over B,IS: Orchestrator crashes — broker re-delivers

    B->>IS: ReserveStockCommand (duplicate)
    IS->>DB: existsBySagaIdAndCommandType(sagaId, RESERVE_STOCK) → true ✅
    IS->>B: SagaReply(STOCK_RESERVED)  ← reply sent, no second reservation
    Note over IS: Business action skipped — idempotency guard fired
```

---

## 6. RabbitMQ topology

```mermaid
graph LR
    ORC[Orchestrator\norder-service]

    subgraph saga.commands exchange
        RC[routing: inventory.reserve]
        RL[routing: inventory.release]
        PC[routing: payment.charge]
    end

    subgraph Queues
        IQ[inventory.commands]
        PQ[payment.commands]
        RQ[order.saga.replies]
    end

    subgraph saga.replies exchange
        SR[routing: saga.reply]
    end

    ORC -->|ReserveStockCommand| RC
    ORC -->|ReleaseStockCommand| RL
    ORC -->|ChargeCardCommand| PC

    RC --> IQ
    RL --> IQ
    PC --> PQ

    IQ --> IS[InventoryService]
    PQ --> PS[PaymentService]

    IS -->|SagaReply| SR
    PS -->|SagaReply| SR
    SR --> RQ
    RQ --> ORC
```
