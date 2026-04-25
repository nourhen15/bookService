package com.projectpi.bookingservice.client;

import com.projectpi.bookingservice.client.dto.*;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name = "fleet-service")
public interface FleetClient {

    @GetMapping("/schedules/{id}")
    FleetScheduleDTO getSchedule(@PathVariable("id") Long id);

    @GetMapping("/buses/{id}")
    FleetBusDTO getBus(@PathVariable("id") Long id);

    @PutMapping("/schedules/{id}/decrease-seats")
    void decreaseSeats(@PathVariable("id") Long id, @RequestParam int seats);

    @PutMapping("/schedules/{id}/increase-seats")
    void increaseSeats(@PathVariable("id") Long id, @RequestParam int seats);
}