package com.workshop.saga.after.inventory.idempotency;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * FIX: idempotency guard keyed by (sagaId + commandType).
 *
 * If the orchestrator re-sends a command after a JVM crash (at-least-once delivery),
 * this row is found and the listener skips the business action. The reply is still
 * sent so the orchestrator can advance the saga.
 *
 * The unique constraint on (sagaId, commandType) prevents double-insertion even
 * under concurrent re-delivery, which is possible with parallel consumers.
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
