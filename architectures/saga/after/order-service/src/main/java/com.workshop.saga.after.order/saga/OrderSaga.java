package com.workshop.saga.after.order.saga;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * The persisted state of a single SAGA instance.
 *
 * FIX: this row is the answer to every "before/" visibility problem.
 * GET /api/orders/{id}/saga returns this row at any moment, showing
 * exactly which step the saga is on and when it last changed.
 *
 * FIX: because this row survives JVM restarts, SagaRecoveryJob can
 * resume any saga that was mid-flight when the process died.
 */
@Entity
@Table(name = "order_sagas")
public class OrderSaga {

    @Id
    private String sagaId;

    @Column(nullable = false, unique = true)
    private String orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SagaState state;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    // Populated when the saga completes payment — useful for audit and support queries.
    private String chargeId;

    @Version
    private Long version;

    protected OrderSaga() {}

    public OrderSaga(String sagaId, String orderId) {
        this.sagaId    = sagaId;
        this.orderId   = orderId;
        this.state     = SagaState.STARTED;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public String    getSagaId()    { return sagaId; }
    public String    getOrderId()   { return orderId; }
    public SagaState getState()     { return state; }
    public Instant   getCreatedAt() { return createdAt; }
    public Instant   getUpdatedAt() { return updatedAt; }
    public String    getChargeId()  { return chargeId; }

    public void transitionTo(SagaState newState) {
        this.state     = newState;
        this.updatedAt = Instant.now();
    }

    public void setChargeId(String chargeId) { this.chargeId = chargeId; }

}
