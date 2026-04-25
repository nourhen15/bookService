package com.projectpi.bookingservice.client.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class FleetBusDTO {
    private Long id;
    private String plateNumber;
    private int capacity;
    private String status;
    private Long chauffeurId;
}