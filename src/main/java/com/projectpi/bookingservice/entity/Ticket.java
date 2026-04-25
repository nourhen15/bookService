package com.projectpi.bookingservice.entity;

import com.fasterxml.jackson.annotation.JsonBackReference;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Ticket {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(nullable = false)
    private String seatNumber;

    /**
     * Stores the QR code as a base64-encoded PNG data URL.
     * Format: "data:image/png;base64,<base64-data>"
     * A 300x300 QR PNG is ~25-40KB → use MEDIUMTEXT (up to 16MB).
     */
    @Column(columnDefinition = "MEDIUMTEXT")
    private String qrCode;

    private LocalDateTime issuedAt;

    @Enumerated(EnumType.STRING)
    private TicketStatus status;

    private LocalDateTime cancelledAt;

    @ManyToOne
    @JoinColumn(name = "booking_id")
    @JsonBackReference
    private Booking booking;
}