package com.workshop.saga.after.inventory.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedCommandRepository extends JpaRepository<ProcessedCommand, String> {
    boolean existsBySagaIdAndCommandType(String sagaId, String commandType);
}
