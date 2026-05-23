package com.workshop.saga.after.inventory.domain;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "stock_reservations")
public class StockReservation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    // sagaId is the idempotency anchor — one reservation row per (sagaId, skuId).
    @Column(nullable = false)
    private String sagaId;

    @Column(nullable = false)
    private String orderId;

    @Column(nullable = false)
    private String skuId;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private Instant reservedAt;

    protected StockReservation() {}

    public StockReservation(String sagaId, String orderId, String skuId, int quantity) {
        this.sagaId     = sagaId;
        this.orderId    = orderId;
        this.skuId      = skuId;
        this.quantity   = quantity;
        this.reservedAt = Instant.now();
    }

    public String  getId()         { return id; }
    public String  getSagaId()     { return sagaId; }
    public String  getOrderId()    { return orderId; }
    public String  getSkuId()      { return skuId; }
    public int     getQuantity()   { return quantity; }
    public Instant getReservedAt() { return reservedAt; }
}
