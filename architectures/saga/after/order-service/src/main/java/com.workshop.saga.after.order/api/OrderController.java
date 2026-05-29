package com.workshop.saga.after.order.api;

import com.workshop.saga.after.order.domain.Order;
import com.workshop.saga.after.order.saga.OrderSaga;
import com.workshop.saga.after.order.saga.OrderSagaRepository;
import com.workshop.saga.after.order.service.OrderService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final OrderSagaRepository sagaRepository;

    public OrderController(OrderService orderService, OrderSagaRepository sagaRepository) {
        this.orderService = orderService;
        this.sagaRepository = sagaRepository;
    }

    @PostMapping
    public ResponseEntity<Order> placeOrder(@RequestBody PlaceOrderRequest request) {
        Order order = orderService.placeOrder(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(order);
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<Order> getOrder(@PathVariable String orderId) {
        return orderService.findById(orderId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    // FIX: answers "what state is order abc-123's saga in right now?"
    // Directly addresses the visibility problem from before/.
    @GetMapping("/{orderId}/saga")
    public ResponseEntity<OrderSaga> getSagaState(@PathVariable String orderId) {
        return sagaRepository.findByOrderId(orderId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
