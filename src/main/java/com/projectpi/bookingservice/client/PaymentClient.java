package com.projectpi.bookingservice.client;

import com.projectpi.bookingservice.client.dto.PaymentRequest;
import com.projectpi.bookingservice.client.dto.PaymentResponse;
import com.projectpi.bookingservice.client.dto.RefundRequest;
import com.projectpi.bookingservice.client.dto.RefundResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@FeignClient(name = "payment-service", fallbackFactory = PaymentClientFallbackFactory.class)
public interface PaymentClient {

    @PostMapping("/api/v1/payments/booking/{bookingId}/pay")
    PaymentResponse payForBooking(
            @PathVariable UUID bookingId,
            @RequestBody PaymentRequest request);

    @GetMapping("/api/v1/payments/booking/{bookingId}/status")
    PaymentResponse getPaymentStatus(@PathVariable UUID bookingId);

    @PostMapping("/api/v1/payments/booking/{bookingId}/refund")
    RefundResponse refundBooking(
            @PathVariable UUID bookingId,
            @RequestBody RefundRequest request);
}