package com.projectpi.bookingservice.client.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class FleetRouteDTO {
    private Long id;
    private String departureCity;
    private String arrivalCity;
}