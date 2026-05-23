package com.workshop.saga.after.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StockReservationRepository extends JpaRepository<StockReservation, String> {
    List<StockReservation> findByOrderId(String orderId);
    void deleteByOrderId(String orderId);
}
