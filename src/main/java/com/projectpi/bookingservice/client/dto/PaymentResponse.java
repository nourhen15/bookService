package com.projectpi.bookingservice.client.dto;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentResponse {
    private UUID id;
    private UUID bookingId;
    private UUID userId;
    private BigDecimal amount;
    private String currency;
    private String method;
    private String status;
    private String riskLevel;
    private Double fraudScore;
    private String provider;
    private String providerPaymentId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
