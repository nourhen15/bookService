package com.projectpi.bookingservice.client.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class FleetScheduleDTO {
    private Long id;
    private int availableSeats;
    private double price;
    private Long busId;
    private Long routeId;
    private LocalDateTime departureTime;   // used for cancel-deadline enforcement
}