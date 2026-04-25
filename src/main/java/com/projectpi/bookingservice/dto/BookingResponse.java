package com.projectpi.bookingservice.dto;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BookingResponse {
    private UUID id;
    private UUID userId;
    private Long routeId;
    private Long busId;
    private Long scheduleId;
    private BigDecimal totalPrice;
    private String status;
    private LocalDateTime createdAt;
    private List<TicketResponse> tickets;
}
