package com.workshop.saga.after.payment.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedCommandRepository extends JpaRepository<ProcessedCommand, String> {
    boolean existsBySagaIdAndCommandType(String sagaId, String commandType);
}
