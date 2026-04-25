package com.projectpi.bookingservice.client.dto;

import lombok.*;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentRequest {
    private UUID bookingId;
    private UUID userId;
    private BigDecimal amount;
    private PaymentMethodRequest paymentMethod;
}