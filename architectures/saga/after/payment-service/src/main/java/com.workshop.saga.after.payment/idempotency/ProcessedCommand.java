package com.workshop.saga.after.payment.idempotency;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * FIX: idempotency guard keyed by (sagaId + commandType).
 *
 * If the orchestrator re-sends ChargeCard after a JVM crash, this row is found
 * and the listener skips the charge — re-reads the existing Payment row and
 * returns the same chargeId in the reply. The customer is never charged twice.
 */
@Entity
@Table(name = "processed_commands",
       uniqueConstraints = @UniqueConstraint(columnNames = {"sagaId", "commandType"}))
public class ProcessedCommand {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false)
    private String sagaId;

    @Column(nullable = false)
    private String commandType;

    @Column(nullable = false)
    private Instant processedAt;

    protected ProcessedCommand() {}

    public ProcessedCommand(String sagaId, String commandType) {
        this.sagaId      = sagaId;
        this.commandType = commandType;
        this.processedAt = Instant.now();
    }

    public String  getSagaId()      { return sagaId; }
    public String  getCommandType() { return commandType; }
    public Instant getProcessedAt() { return processedAt; }
}
