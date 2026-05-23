package com.workshop.saga.before.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.Map;

/**
 * HTTP client for PaymentService.
 *
 * PROBLEM: there is no idempotency key on chargeCard().
 * If the API gateway retries POST /api/orders after a timeout, chargeCard() is
 * called again with a fresh orderId. PaymentService has no way to detect it is
 * the same logical charge. The customer is billed twice.
 *
 * PROBLEM: there is no refundCharge() method here at all.
 * If a later step fails after payment succeeded, there is no compensation path
 * for the charge. The customer is billed for an order that was never fulfilled.
 */
@Component
public class PaymentClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public PaymentClient(RestTemplate restTemplate, @Value("${services.payment.url}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    public String chargeCard(String orderId, BigDecimal amount, String paymentToken) {
        Map<?, ?> response = restTemplate.postForObject(baseUrl + "/api/payments/charge", Map.of("orderId", orderId, "amount", amount, "paymentToken", paymentToken), Map.class);
        return response != null ? (String) response.get("chargeId") : null;
    }

    //OFC we can't undo payment, that why there is a way to do this in payment is Capture Payment
}
