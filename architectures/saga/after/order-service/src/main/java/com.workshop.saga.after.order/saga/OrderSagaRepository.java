package com.workshop.saga.after.order.saga;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OrderSagaRepository extends JpaRepository<OrderSaga, String> {

    Optional<OrderSaga> findByOrderId(String orderId);

    // Used by SagaRecoveryJob to find all non-terminal sagas on startup in case of crashs
    List<OrderSaga> findByStateNotIn(List<SagaState> terminalStates);
}
