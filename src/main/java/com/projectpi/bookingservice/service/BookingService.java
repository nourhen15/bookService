package com.projectpi.bookingservice.service;

import com.google.zxing.WriterException;
import com.projectpi.bookingservice.client.FleetClient;
import com.projectpi.bookingservice.client.PaymentClient;
import com.projectpi.bookingservice.client.dto.*;
import com.projectpi.bookingservice.dto.BookingAnalysisResponse;
import com.projectpi.bookingservice.dto.CancelTicketsRequest;
import com.projectpi.bookingservice.dto.CancelTicketsResponse;
import com.projectpi.bookingservice.dto.CreateBookingRequest;
import com.projectpi.bookingservice.dto.TicketResponse;
import com.projectpi.bookingservice.entity.Booking;
import com.projectpi.bookingservice.entity.BookingStatus;
import com.projectpi.bookingservice.entity.Ticket;
import com.projectpi.bookingservice.entity.TicketStatus;
import com.projectpi.bookingservice.repository.BookingRepository;
import com.projectpi.bookingservice.repository.TicketRepository;
import jakarta.mail.MessagingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private static final String PAYMENT_COMPLETED               = "COMPLETED";
    private static final String PAYMENT_SERVICE_UNAVAILABLE     = "SERVICE_UNAVAILABLE";
    // Used ONLY as fallback if analysis service is unreachable
    private static final long   FALLBACK_CANCEL_DEADLINE_HOURS  = 24;

    private final BookingRepository      bookingRepository;
    private final TicketRepository       ticketRepository;
    private final PaymentClient          paymentClient;
    private final FleetClient            fleetClient;
    private final QrCodeService          qrCodeService;
    private final TicketEmailService     ticketEmailService;
    private final BookingAnalysisService analysisService;

    public BookingService(BookingRepository bookingRepository,
                          TicketRepository ticketRepository,
                          PaymentClient paymentClient,
                          FleetClient fleetClient,
                          QrCodeService qrCodeService,
                          TicketEmailService ticketEmailService,
                          @Lazy BookingAnalysisService analysisService) {
        this.bookingRepository  = bookingRepository;
        this.ticketRepository   = ticketRepository;
        this.paymentClient      = paymentClient;
        this.fleetClient        = fleetClient;
        this.qrCodeService      = qrCodeService;
        this.ticketEmailService = ticketEmailService;
        this.analysisService    = analysisService;
    }

    // ── CREATE BOOKING ─────────────────────────────────────────
    @Transactional
    public Booking createBooking(UUID userId, CreateBookingRequest request) {
        FleetScheduleDTO schedule;
        try {
            schedule = fleetClient.getSchedule(request.getScheduleId());
        } catch (Exception e) {
            log.error("Failed to fetch schedule {} from fleet service", request.getScheduleId(), e);
            throw new RuntimeException("Unable to retrieve schedule information");
        }

        int ticketsCount = request.getTickets().size();
        if (schedule.getAvailableSeats() < ticketsCount) {
            throw new IllegalArgumentException("Not enough available seats on this schedule");
        }

        try {
            fleetClient.decreaseSeats(request.getScheduleId(), ticketsCount);
        } catch (Exception e) {
            log.error("Failed to decrease seats on schedule {}", request.getScheduleId(), e);
            throw new RuntimeException("Unable to reserve seats, please try again");
        }

        LocalDateTime now = LocalDateTime.now();
        Booking booking = Booking.builder()
                .userId(userId)
                .busId(schedule.getBusId())
                .routeId(schedule.getRouteId())
                .scheduleId(schedule.getId())
                .totalPrice(BigDecimal.valueOf(schedule.getPrice() * ticketsCount))
                .status(BookingStatus.PENDING)
                .createdAt(now)
                .tickets(request.getTickets().stream()
                        .map(tReq -> {
                            Ticket ticket = new Ticket();
                            ticket.setSeatNumber(tReq.getSeatNumber());
                            ticket.setStatus(TicketStatus.ISSUED);
                            ticket.setIssuedAt(now);
                            ticket.setBooking(null);
                            ticket.setQrCode(generateQrBase64ForSeat(tReq.getSeatNumber(), now));
                            return ticket;
                        })
                        .collect(Collectors.toList()))
                .build();

        booking.getTickets().forEach(t -> t.setBooking(booking));

        Booking saved;
        try {
            saved = bookingRepository.save(booking);
        } catch (Exception e) {
            log.error("Failed to save booking, rolling back seats on schedule {}", request.getScheduleId(), e);
            try { fleetClient.increaseSeats(request.getScheduleId(), ticketsCount); }
            catch (Exception re) { log.error("Rollback failed: {}", re.getMessage()); }
            throw e;
        }

        for (Ticket ticket : saved.getTickets()) {
            String qrContent = QrCodeService.buildQrContent(
                    ticket.getId().toString(), saved.getId().toString(),
                    ticket.getSeatNumber(), ticket.getIssuedAt().toString());
            ticket.setQrCode(generateQrBase64(qrContent));
        }
        ticketRepository.saveAll(saved.getTickets());

        log.info("Booking created: id={}, scheduleId={}, tickets={}", saved.getId(),
                schedule.getId(), saved.getTickets().size());
        return saved;
    }

    public List<Booking> getAllBookings()             { return bookingRepository.findAll(); }
    public List<Booking> getMyBookings(UUID userId)  { return bookingRepository.findByUserId(userId); }
    public Booking getBooking(UUID id) {
        return bookingRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Booking not found: " + id));
    }
    public void deleteBooking(UUID id) { bookingRepository.deleteById(id); }

    // ── CANCEL WHOLE BOOKING ───────────────────────────────────
    @Transactional
    public Booking cancelBooking(UUID id) {
        Booking booking = getBooking(id);

        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            try {
                RefundResponse refund = paymentClient.refundBooking(id,
                        RefundRequest.builder().requestedBy("booking-service")
                                .reason("Booking cancelled by user").build());
                log.info("Refund requested for booking {}: status={}", id, refund.getStatus());
            } catch (Exception e) {
                log.error("Refund failed for booking {}. Manual refund may be required.", id, e);
            }
        }

        if (booking.getScheduleId() != null && booking.getTickets() != null) {
            try {
                fleetClient.increaseSeats(booking.getScheduleId(), booking.getTickets().size());
            } catch (Exception e) {
                log.error("Failed to release seats for cancelled booking {}", id, e);
            }
        }

        booking.setStatus(BookingStatus.CANCELLED);
        return bookingRepository.save(booking);
    }

    // ── CONFIRM BOOKING ────────────────────────────────────────
    @Transactional
    public Booking confirmBooking(UUID id, PaymentMethodRequest paymentMethod) {
        Booking booking = getBooking(id);
        if (booking.getStatus() != BookingStatus.PENDING) {
            throw new IllegalStateException("Cannot confirm booking — current status: " + booking.getStatus());
        }

        try {
            PaymentResponse payment = paymentClient.payForBooking(id, PaymentRequest.builder()
                    .userId(booking.getUserId()).amount(booking.getTotalPrice())
                    .paymentMethod(paymentMethod).build());

            if (PAYMENT_SERVICE_UNAVAILABLE.equals(payment.getStatus())) return booking;
            booking.setStatus(PAYMENT_COMPLETED.equals(payment.getStatus())
                    ? BookingStatus.CONFIRMED : BookingStatus.PAYMENT_FAILED);
        } catch (Exception e) {
            log.error("Payment error for booking {}: {}", id, e.getMessage(), e);
            booking.setStatus(BookingStatus.PAYMENT_FAILED);
        }

        return bookingRepository.save(booking);
    }

    // ── SEND TICKETS BY EMAIL ──────────────────────────────────
    public void sendTicketsByEmail(UUID bookingId, UUID userId) {
        Booking booking = getBooking(bookingId);
        if (!booking.getUserId().equals(userId))
            throw new IllegalArgumentException("You are not the owner of this booking");
        if (booking.getStatus() != BookingStatus.CONFIRMED)
            throw new IllegalStateException("Tickets can only be emailed for CONFIRMED bookings.");
        try {
            ticketEmailService.sendTickets(booking, userId);
        } catch (MessagingException | java.io.UnsupportedEncodingException e) {
            throw new RuntimeException("Failed to send email. Please try again later.");
        }
    }

    // ── CANCEL INDIVIDUAL TICKETS ──────────────────────────────
    @Transactional
    public CancelTicketsResponse cancelTickets(UUID bookingId, UUID userId,
                                               CancelTicketsRequest request) {
        // 1. Validate booking
        Booking booking = getBooking(bookingId);
        if (!booking.getUserId().equals(userId))
            throw new IllegalArgumentException("You are not the owner of this booking");
        if (booking.getStatus() != BookingStatus.CONFIRMED)
            throw new IllegalStateException("Ticket cancellation is only allowed on CONFIRMED bookings.");

        // 2. ── SMART deadline check (replaces hardcoded 24h) ───────────────
        LocalDateTime deadline;
        long          deadlineHours;

        try {
            BookingAnalysisResponse analysis = analysisService.analyze(bookingId);
            deadline      = analysis.getDeadlineExpiresAt();
            deadlineHours = analysis.getRecommendedDeadlineHours();
            log.info("Smart cancel deadline for booking {}: {}h → expires at {}",
                    bookingId, deadlineHours, deadline);
        } catch (Exception e) {
            log.warn("Analysis unavailable for booking {} — using {}h fallback. Cause: {}",
                    bookingId, FALLBACK_CANCEL_DEADLINE_HOURS, e.getMessage());
            try {
                FleetScheduleDTO schedule = fleetClient.getSchedule(booking.getScheduleId());
                if (schedule.getDepartureTime() == null)
                    throw new RuntimeException("Departure time unavailable — cannot verify deadline");
                deadline      = schedule.getDepartureTime().minusHours(FALLBACK_CANCEL_DEADLINE_HOURS);
                deadlineHours = FALLBACK_CANCEL_DEADLINE_HOURS;
            } catch (Exception fe) {
                throw new RuntimeException("Unable to verify cancellation deadline — please try again");
            }
        }

        if (LocalDateTime.now().isAfter(deadline)) {
            throw new IllegalStateException(
                    "Cancellation deadline has passed. Must cancel at least " + deadlineHours +
                            "h before departure (smart deadline expired at: " + deadline + ").");
        }

        // 3. Validate tickets
        List<UUID>   requestedIds    = request.getTicketIds();
        List<Ticket> ticketsToCancel = ticketRepository.findByIdInAndBookingId(requestedIds, bookingId);

        if (ticketsToCancel.size() != requestedIds.size())
            throw new IllegalArgumentException("Some ticket IDs are invalid or do not belong to this booking");

        List<Ticket> notIssued = ticketsToCancel.stream()
                .filter(t -> t.getStatus() != TicketStatus.ISSUED).collect(Collectors.toList());
        if (!notIssued.isEmpty()) {
            throw new IllegalArgumentException("The following tickets cannot be cancelled (not ISSUED): " +
                    notIssued.stream().map(t -> t.getId().toString()).collect(Collectors.joining(", ")));
        }

        // 4. Refund calculation
        long activeCount = booking.getTickets().stream()
                .filter(t -> t.getStatus() == TicketStatus.ISSUED).count();
        BigDecimal pricePerTicket = booking.getTotalPrice()
                .divide(BigDecimal.valueOf(activeCount), 2, RoundingMode.HALF_UP);
        BigDecimal refundAmount  = pricePerTicket.multiply(BigDecimal.valueOf(ticketsToCancel.size()));
        BigDecimal newTotalPrice = booking.getTotalPrice().subtract(refundAmount);

        // 5. Mark CANCELLED
        LocalDateTime cancelledAt = LocalDateTime.now();
        ticketsToCancel.forEach(t -> { t.setStatus(TicketStatus.CANCELLED); t.setCancelledAt(cancelledAt); });
        ticketRepository.saveAll(ticketsToCancel);

        // 6. Release seats
        try {
            fleetClient.increaseSeats(booking.getScheduleId(), ticketsToCancel.size());
        } catch (Exception e) {
            log.error("Failed to release seats for booking {} — manual fix needed", bookingId, e);
        }

        // 7. Partial refund
        String refundStatus = "NOT_REQUESTED";
        try {
            RefundResponse refund = paymentClient.refundBooking(bookingId,
                    RefundRequest.builder().requestedBy("booking-service")
                            .reason("Partial cancellation: " + ticketsToCancel.size() + " ticket(s)")
                            .amount(refundAmount).build());
            refundStatus = refund.getStatus();
        } catch (Exception e) {
            log.error("Partial refund failed for booking {} — manual refund required", bookingId, e);
            refundStatus = "REFUND_REQUEST_FAILED";
        }

        // 8. Update booking
        booking.setTotalPrice(newTotalPrice);
        boolean allCancelled = booking.getTickets().stream()
                .allMatch(t -> t.getStatus() == TicketStatus.CANCELLED);
        if (allCancelled) booking.setStatus(BookingStatus.CANCELLED);
        bookingRepository.save(booking);

        // 9. Response
        List<TicketResponse> cancelledResponses = ticketsToCancel.stream()
                .map(t -> TicketResponse.builder().id(t.getId()).seatNumber(t.getSeatNumber())
                        .qrCode(t.getQrCode()).issuedAt(t.getIssuedAt())
                        .status(t.getStatus().name()).cancelledAt(t.getCancelledAt()).build())
                .collect(Collectors.toList());

        return CancelTicketsResponse.builder()
                .bookingId(bookingId)
                .cancelledTickets(cancelledResponses)
                .refundedAmount(refundAmount)
                .newTotalPrice(newTotalPrice)
                .refundStatus(refundStatus)
                .message(allCancelled ? "All tickets cancelled. Booking is now closed."
                        : ticketsToCancel.size() + " ticket(s) cancelled. Booking remains active with "
                        + (activeCount - ticketsToCancel.size()) + " ticket(s).")
                .build();
    }

    // ── Helpers ────────────────────────────────────────────────
    private String generateQrBase64(String content) {
        try {
            byte[] png = qrCodeService.generateQrPng(content);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
        } catch (WriterException | IOException e) {
            log.warn("QR generation failed: {}", e.getMessage());
            return "QR-GENERATION-FAILED";
        }
    }

    private String generateQrBase64ForSeat(String seatNumber, LocalDateTime issuedAt) {
        return generateQrBase64("SEAT:" + seatNumber + "|ISSUED:" + issuedAt);
    }

    public List<String> getBookedSeatsForSchedule(Long scheduleId) {
        return bookingRepository.findByScheduleId(scheduleId).stream()
                .filter(b -> b.getStatus() != BookingStatus.CANCELLED)
                .flatMap(b -> b.getTickets().stream())
                .filter(t -> t.getStatus() == TicketStatus.ISSUED)
                .map(Ticket::getSeatNumber).distinct().collect(Collectors.toList());
    }
}