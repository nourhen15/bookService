package com.projectpi.bookingservice.controller;

import com.projectpi.bookingservice.client.dto.PaymentMethodRequest;
import com.projectpi.bookingservice.dto.*;
import com.projectpi.bookingservice.entity.Booking;
import com.projectpi.bookingservice.service.BookingAnalysisService;
import com.projectpi.bookingservice.service.BookingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/bookings")
public class BookingController {

    private final BookingService         bookingService;
    private final BookingAnalysisService analysisService;

    public BookingController(BookingService bookingService,
                             BookingAnalysisService analysisService) {
        this.bookingService  = bookingService;
        this.analysisService = analysisService;
    }

    // ── CREATE ─────────────────────────────────────────────────
    @PostMapping
    public ResponseEntity<BookingResponse> create(
            @RequestBody CreateBookingRequest request,
            @RequestHeader("X-User-Id") String userIdStr) {
        UUID userId = UUID.fromString(userIdStr);
        Booking created = bookingService.createBooking(userId, request);
        return new ResponseEntity<>(toResponse(created), HttpStatus.CREATED);
    }

    // ── GET MY BOOKINGS ────────────────────────────────────────
    @GetMapping
    public ResponseEntity<List<BookingResponse>> getMyBookings(
            @RequestHeader("X-User-Id") String userIdStr) {
        UUID userId = UUID.fromString(userIdStr);
        List<BookingResponse> responses = bookingService.getMyBookings(userId)
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        return ResponseEntity.ok(responses);
    }

    // ── GET ALL (admin) ────────────────────────────────────────
    @GetMapping("/all")
    public ResponseEntity<List<BookingResponse>> getAll() {
        List<BookingResponse> responses = bookingService.getAllBookings()
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        return ResponseEntity.ok(responses);
    }

    // ── GET BY ID ──────────────────────────────────────────────
    @GetMapping("/{id}")
    public ResponseEntity<BookingResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(toResponse(bookingService.getBooking(id)));
    }

    // ── DELETE ─────────────────────────────────────────────────
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        bookingService.deleteBooking(id);
        return ResponseEntity.noContent().build();
    }

    // ── CANCEL WHOLE BOOKING ───────────────────────────────────
    @PutMapping("/{id}/cancel")
    public ResponseEntity<BookingResponse> cancel(@PathVariable UUID id) {
        return ResponseEntity.ok(toResponse(bookingService.cancelBooking(id)));
    }

    // ── CONFIRM (trigger payment) ──────────────────────────────
    @PutMapping("/{id}/confirm")
    public ResponseEntity<BookingResponse> confirm(
            @PathVariable UUID id,
            @RequestBody PaymentMethodRequest paymentMethod) {
        return ResponseEntity.ok(toResponse(bookingService.confirmBooking(id, paymentMethod)));
    }

    // ── CANCEL INDIVIDUAL TICKETS ──────────────────────────────
    @PutMapping("/{id}/tickets/cancel")
    public ResponseEntity<CancelTicketsResponse> cancelTickets(
            @PathVariable UUID id,
            @RequestHeader("X-User-Id") String userIdStr,
            @Valid @RequestBody CancelTicketsRequest request) {
        UUID userId = UUID.fromString(userIdStr);
        return ResponseEntity.ok(bookingService.cancelTickets(id, userId, request));
    }

    // ── SEND TICKETS BY EMAIL ──────────────────────────────────
    @PostMapping("/{id}/send-tickets")
    public ResponseEntity<Map<String, String>> sendTickets(
            @PathVariable UUID id,
            @RequestHeader("X-User-Id") String userIdStr) {
        UUID userId = UUID.fromString(userIdStr);
        bookingService.sendTicketsByEmail(id, userId);
        return ResponseEntity.ok(Map.of("message",
                "Tickets sent successfully to your email address."));
    }

    // ── GET BOOKED SEATS FOR A SCHEDULE ───────────────────────
    @GetMapping("/booked-seats")
    public ResponseEntity<List<String>> getBookedSeats(@RequestParam Long scheduleId) {
        return ResponseEntity.ok(bookingService.getBookedSeatsForSchedule(scheduleId));
    }

    // ── AI ANALYSIS ────────────────────────────────────────────
    /**
     * POST /api/v1/bookings/{id}/analyze
     * Returns no-show risk score + smart cancellation deadline for this booking.
     * No request body needed — all data is derived from booking history + fleet.
     */
    @PostMapping("/{id}/analyze")
    public ResponseEntity<BookingAnalysisResponse> analyze(
            @PathVariable UUID id,
            @RequestHeader("X-User-Id") String userIdStr) {
        // optional: you could verify the booking belongs to this user here
        return ResponseEntity.ok(analysisService.analyze(id));
    }

    // ── Entity → DTO mapper ────────────────────────────────────
    private BookingResponse toResponse(Booking booking) {
        List<TicketResponse> ticketResponses = booking.getTickets() != null
                ? booking.getTickets().stream()
                .map(t -> TicketResponse.builder()
                        .id(t.getId())
                        .seatNumber(t.getSeatNumber())
                        .qrCode(t.getQrCode())
                        .issuedAt(t.getIssuedAt())
                        .status(t.getStatus() != null ? t.getStatus().name() : null)
                        .cancelledAt(t.getCancelledAt())
                        .build())
                .collect(Collectors.toList())
                : Collections.emptyList();

        return BookingResponse.builder()
                .id(booking.getId())
                .userId(booking.getUserId())
                .routeId(booking.getRouteId())
                .busId(booking.getBusId())
                .scheduleId(booking.getScheduleId())
                .totalPrice(booking.getTotalPrice())
                .status(booking.getStatus() != null ? booking.getStatus().name() : null)
                .createdAt(booking.getCreatedAt())
                .tickets(ticketResponses)
                .build();
    }
}