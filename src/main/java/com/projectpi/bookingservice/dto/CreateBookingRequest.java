package com.projectpi.bookingservice.dto;

import lombok.*;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CreateBookingRequest {
    private Long scheduleId;
    private List<TicketRequest> tickets;
}