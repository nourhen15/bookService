package com.projectpi.bookingservice.dto;

import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TicketResponse {
    private UUID id;
    private String seatNumber;
    private String qrCode;
    private LocalDateTime issuedAt;
    private String status;
    private LocalDateTime cancelledAt;   // populated when ticket is cancelled
}