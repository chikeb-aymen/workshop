package com.workshop.saga.after.payment.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    // sagaId is both the idempotency anchor and the correlation key back to the orchestrator.
    @Column(nullable = false, unique = true)
    private String sagaId;

    @Column(nullable = false)
    private String orderId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    // chargeId is the reference returned by the payment provider.
    // On re-delivery, this same chargeId is returned in the reply — no second charge.
    @Column(nullable = false)
    private String chargeId;

    @Column(nullable = false)
    private Instant chargedAt;

    protected Payment() {}

    public Payment(String sagaId, String orderId, BigDecimal amount, String chargeId) {
        this.sagaId    = sagaId;
        this.orderId   = orderId;
        this.amount    = amount;
        this.chargeId  = chargeId;
        this.chargedAt = Instant.now();
    }

    public String     getId()       { return id; }
    public String     getSagaId()   { return sagaId; }
    public String     getOrderId()  { return orderId; }
    public BigDecimal getAmount()   { return amount; }
    public String     getChargeId() { return chargeId; }
    public Instant    getChargedAt(){ return chargedAt; }
}
