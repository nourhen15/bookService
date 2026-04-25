package com.projectpi.bookingservice.repository;

import com.projectpi.bookingservice.entity.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TicketRepository extends JpaRepository<Ticket, UUID> {

    /** All tickets belonging to a given booking. */
    List<Ticket> findByBookingId(UUID bookingId);

    /** Subset of ticket IDs that must also belong to a specific booking (security check). */
    List<Ticket> findByIdInAndBookingId(List<UUID> ids, UUID bookingId);
}