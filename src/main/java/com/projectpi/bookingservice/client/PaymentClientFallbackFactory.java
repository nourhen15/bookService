package com.projectpi.bookingservice.client;

import com.projectpi.bookingservice.client.dto.PaymentRequest;
import com.projectpi.bookingservice.client.dto.PaymentResponse;
import com.projectpi.bookingservice.client.dto.RefundRequest;
import com.projectpi.bookingservice.client.dto.RefundResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * FallbackFactory gives access to the cause (Throwable), allowing us to
 * distinguish timeout / 4xx / 5xx and log the real reason for the failure.
 */
@Component
public class PaymentClientFallbackFactory implements FallbackFactory<PaymentClient> {

    private static final Logger log = LoggerFactory.getLogger(PaymentClientFallbackFactory.class);

    @Override
    public PaymentClient create(Throwable cause) {
        return new PaymentClient() {

            @Override
            public PaymentResponse payForBooking(UUID bookingId, PaymentRequest request) {
                log.error("Payment service unavailable for booking {}. Cause: {}",
                        bookingId, cause.getMessage(), cause);
                return PaymentResponse.builder()
                        .id(null)
                        .bookingId(bookingId)
                        .userId(request.getUserId())
                        .amount(request.getAmount())
                        .status("SERVICE_UNAVAILABLE")
                        .build();
            }

            @Override
            public PaymentResponse getPaymentStatus(UUID bookingId) {
                log.error("Payment service unavailable for status check on booking {}. Cause: {}",
                        bookingId, cause.getMessage(), cause);
                return PaymentResponse.builder()
                        .bookingId(bookingId)
                        .status("SERVICE_UNAVAILABLE")
                        .build();
            }

            @Override
            public RefundResponse refundBooking(UUID bookingId, RefundRequest request) {
                log.error("Payment service unavailable for refund on booking {}. Cause: {}",
                        bookingId, cause.getMessage(), cause);
                return RefundResponse.builder()
                        .status("SERVICE_UNAVAILABLE")
                        .build();
            }
        };
    }
}
