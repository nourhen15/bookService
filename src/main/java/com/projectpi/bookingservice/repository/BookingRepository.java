package com.projectpi.bookingservice.repository;

import com.projectpi.bookingservice.entity.Booking;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    /** Returns only the bookings belonging to a specific user. */
    List<Booking> findByUserId(UUID userId);
    List<Booking> findByScheduleId(Long scheduleId);
}