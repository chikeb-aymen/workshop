package com.workshop.saga.after.order.saga;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * On every startup, queries for all sagas not in a terminal state and re-sends
 * the appropriate command. Participant services are idempotent — receiving a
 * command a second time (because the JVM died mid-flight) is always safe.
 *
 * This runs once at startup, not on a schedule. For long-running sagas that could
 * stall mid-flight without a JVM restart (e.g. a participant service down for hours),
 * add a @Scheduled job that finds sagas whose updatedAt is older than a threshold
 * and calls orchestrator.retry() on them.
 */
@Component
public class SagaRecoveryJob {

    private static final Logger LOGGER = LoggerFactory.getLogger(SagaRecoveryJob.class);

    private final OrderSagaRepository    sagaRepository;
    private final OrderSagaOrchestrator  orchestrator;

    public SagaRecoveryJob(OrderSagaRepository sagaRepository,
                           OrderSagaOrchestrator orchestrator) {
        this.sagaRepository = sagaRepository;
        this.orchestrator   = orchestrator;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverStuckSagas() {
        List<OrderSaga> stuckSagas = sagaRepository.findByStateNotIn(
                List.of(SagaState.COMPLETED, SagaState.CANCELLED)
        );

        if (stuckSagas.isEmpty()) {
            LOGGER.info("[RECOVERY] No stuck sagas found. System is clean.");
            return;
        }

        LOGGER.warn("[RECOVERY] Found {} stuck saga(s). Re-sending commands.", stuckSagas.size());
        stuckSagas.forEach(orchestrator::retry);
    }
}
