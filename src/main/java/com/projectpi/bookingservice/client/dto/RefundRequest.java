package com.projectpi.bookingservice.client.dto;

import lombok.*;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RefundRequest {
    private String requestedBy;
    private String reason;
    private BigDecimal amount;   // null = full refund, non-null = partial refund
}