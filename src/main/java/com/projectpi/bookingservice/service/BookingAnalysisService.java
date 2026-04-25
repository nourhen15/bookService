package com.projectpi.bookingservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectpi.bookingservice.client.FleetClient;
import com.projectpi.bookingservice.client.dto.FleetBusDTO;
import com.projectpi.bookingservice.client.dto.FleetScheduleDTO;
import com.projectpi.bookingservice.dto.BookingAnalysisResponse;
import com.projectpi.bookingservice.entity.Booking;
import com.projectpi.bookingservice.entity.BookingStatus;
import com.projectpi.bookingservice.repository.BookingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class BookingAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(BookingAnalysisService.class);

    // Deadline bounds (hours)
    private static final long MIN_DEADLINE_HOURS  = 2;
    private static final long BASE_DEADLINE_HOURS = 24;
    private static final long MAX_DEADLINE_HOURS  = 72;

    private static final int DEFAULT_BUS_CAPACITY = 40;

    private final BookingRepository bookingRepository;
    private final FleetClient       fleetClient;
    private final ObjectMapper      objectMapper = new ObjectMapper();
    private final HttpClient        httpClient   = HttpClient.newHttpClient();

    @Value("${anthropic.api.key:}")
    private String anthropicApiKey;

    public BookingAnalysisService(BookingRepository bookingRepository,
                                  FleetClient fleetClient) {
        this.bookingRepository = bookingRepository;
        this.fleetClient       = fleetClient;
    }

    // ─────────────────────────────────────────────────────────────
    public BookingAnalysisResponse analyze(UUID bookingId) {

        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new RuntimeException("Booking not found: " + bookingId));

        UUID userId = booking.getUserId();

        // ── 1. User history ────────────────────────────────────
        List<Booking> userHistory     = bookingRepository.findByUserId(userId);
        int           totalBookings   = userHistory.size();
        int           cancelledBookings = (int) userHistory.stream()
                .filter(b -> b.getStatus() == BookingStatus.CANCELLED).count();
        double cancellationRate = totalBookings > 0
                ? (double) cancelledBookings / totalBookings : 0.0;

        // ── 2. Fleet data ──────────────────────────────────────
        FleetScheduleDTO schedule       = null;
        int              busCapacity    = DEFAULT_BUS_CAPACITY;
        int              availableSeats = DEFAULT_BUS_CAPACITY / 2;
        long             hoursUntilDep  = 48;

        try {
            schedule       = fleetClient.getSchedule(booking.getScheduleId());
            availableSeats = Math.max(0, schedule.getAvailableSeats());

            if (schedule.getDepartureTime() != null) {
                hoursUntilDep = ChronoUnit.HOURS.between(
                        LocalDateTime.now(), schedule.getDepartureTime());
                hoursUntilDep = Math.max(0, hoursUntilDep);
            }

            if (schedule.getBusId() != null) {
                try {
                    FleetBusDTO bus = fleetClient.getBus(schedule.getBusId());
                    if (bus != null && bus.getCapacity() > 0) busCapacity = bus.getCapacity();
                } catch (Exception busEx) {
                    log.warn("Could not fetch bus {} — using default capacity. Cause: {}",
                            schedule.getBusId(), busEx.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Could not fetch schedule {} — using fallbacks. Cause: {}",
                    booking.getScheduleId(), e.getMessage());
        }

        int occupancyPercent = (int) Math.round(
                100.0 * (busCapacity - availableSeats) / busCapacity);
        occupancyPercent = Math.max(0, Math.min(100, occupancyPercent));

        // ── 3. No-Show Score ───────────────────────────────────
        double       score         = 0.0;
        List<String> noShowReasons = new ArrayList<>();

        score += cancellationRate * 0.45;
        if (cancellationRate > 0.4)
            noShowReasons.add("Cancelled " + cancelledBookings + " of " + totalBookings
                    + " past bookings (" + (int)(cancellationRate * 100) + "%)");

        if (hoursUntilDep > 168) {
            score += 0.20;
            noShowReasons.add("Booked " + (hoursUntilDep / 24) + " days before departure");
        } else if (hoursUntilDep > 72) {
            score += 0.10;
        }

        if (booking.getTotalPrice() != null) {
            double price = booking.getTotalPrice().doubleValue();
            if (price < 15) {
                score += 0.20;
                noShowReasons.add("Low-price ticket (< 15 TND) — lower financial commitment");
            } else if (price < 30) {
                score += 0.10;
            }
        }

        if (totalBookings <= 2) {
            score += 0.15;
            noShowReasons.add("New user — limited booking history");
        }

        score = Math.min(1.0, score);

        BookingAnalysisResponse.RiskLevel risk;
        if (score >= 0.60)      risk = BookingAnalysisResponse.RiskLevel.HIGH;
        else if (score >= 0.30) risk = BookingAnalysisResponse.RiskLevel.MEDIUM;
        else                    risk = BookingAnalysisResponse.RiskLevel.LOW;

        if (noShowReasons.isEmpty())
            noShowReasons.add("Good track record — consistent, reliable traveler");

        // ── 4. Smart Cancellation Deadline ─────────────────────
        long         deadlineHours   = BASE_DEADLINE_HOURS;
        List<String> deadlineReasons = new ArrayList<>();

        if (occupancyPercent >= 85) {
            deadlineHours = Math.max(MIN_DEADLINE_HOURS, deadlineHours - 16);
            deadlineReasons.add("Bus is " + occupancyPercent + "% full — high demand route");
        } else if (occupancyPercent >= 60) {
            deadlineHours = Math.max(MIN_DEADLINE_HOURS, deadlineHours - 8);
            deadlineReasons.add("Bus is " + occupancyPercent + "% full — moderate demand");
        } else {
            deadlineReasons.add("Bus has plenty of available seats");
        }

        if (cancellationRate == 0.0 && totalBookings >= 3) {
            deadlineHours = Math.min(MAX_DEADLINE_HOURS, deadlineHours + 24);
            deadlineReasons.add("Zero cancellations in " + totalBookings
                    + " bookings — trusted traveler bonus");
        } else if (cancellationRate > 0.5) {
            deadlineHours = Math.max(MIN_DEADLINE_HOURS, deadlineHours - 12);
            deadlineReasons.add("High cancellation rate — stricter policy applies");
        }

        if (hoursUntilDep > 0 && hoursUntilDep < deadlineHours) {
            deadlineHours = Math.max(MIN_DEADLINE_HOURS, hoursUntilDep / 2);
            deadlineReasons.add("Departure is imminent — deadline adjusted");
        }

        LocalDateTime deadlineExpiresAt = (schedule != null && schedule.getDepartureTime() != null)
                ? schedule.getDepartureTime().minusHours(deadlineHours)
                : LocalDateTime.now().plusHours(deadlineHours);

        // ── 5. Claude AI narrative ─────────────────────────────
        String aiNarrative = generateAiNarrative(
                risk, score, noShowReasons, deadlineHours, deadlineReasons,
                occupancyPercent, totalBookings, cancelledBookings,
                booking.getTotalPrice() != null ? booking.getTotalPrice().doubleValue() : 0);

        // ── 6. Build response ──────────────────────────────────
        return BookingAnalysisResponse.builder()
                .noShowRisk(risk)
                .noShowScore(Math.round(score * 100.0) / 100.0)
                .noShowReasons(noShowReasons)
                .recommendedDeadlineHours(deadlineHours)
                .deadlineExpiresAt(deadlineExpiresAt)
                .deadlineReasons(deadlineReasons)
                .aiNarrative(aiNarrative)
                .userTotalBookings(totalBookings)
                .userCancelledBookings(cancelledBookings)
                .busOccupancyPercent(occupancyPercent)
                .hoursUntilDeparture(hoursUntilDep)
                .ticketPrice(booking.getTotalPrice())
                .build();
    }

    // ── Claude API call ────────────────────────────────────────
    private String generateAiNarrative(BookingAnalysisResponse.RiskLevel risk,
                                       double score,
                                       List<String> noShowReasons,
                                       long deadlineHours,
                                       List<String> deadlineReasons,
                                       int occupancyPercent,
                                       int totalBookings,
                                       int cancelledBookings,
                                       double ticketPrice) {
        if (anthropicApiKey == null || anthropicApiKey.isBlank()) {
            log.warn("Anthropic API key not configured — skipping AI narrative");
            return null;
        }

        String prompt = String.format("""
                You are a friendly booking assistant for PI Transport, a Tunisian bus company.
                Write exactly 2 short sentences (max 30 words each) for this traveler — no markdown, no lists, no greetings.
                Sentence 1: their reliability profile as a traveler.
                Sentence 2: why their cancellation deadline is %dh before departure.

                Context:
                - No-show risk: %s (score: %d%%)
                - Risk reasons: %s
                - Cancellation deadline: %dh before departure
                - Deadline reasons: %s
                - Bus occupancy: %d%%
                - Booking history: %d cancellations out of %d total bookings
                - Ticket price: %.2f TND
                """,
                deadlineHours,
                risk.name(), (int)(score * 100),
                String.join("; ", noShowReasons),
                deadlineHours,
                String.join("; ", deadlineReasons),
                occupancyPercent,
                cancelledBookings, totalBookings,
                ticketPrice);

        try {
            String body = objectMapper.writeValueAsString(java.util.Map.of(
                    "model", "claude-sonnet-4-20250514",
                    "max_tokens", 120,
                    "messages", java.util.List.of(
                            java.util.Map.of("role", "user", "content", prompt)
                    )
            ));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.anthropic.com/v1/messages"))
                    .header("Content-Type", "application/json")
                    .header("x-api-key", anthropicApiKey)
                    .header("anthropic-version", "2023-06-01")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString());

            JsonNode root = objectMapper.readTree(response.body());
            String narrative = root.path("content").get(0).path("text").asText("").trim();
            log.info("Claude AI narrative generated for analysis");
            return narrative;

        } catch (Exception e) {
            log.warn("Claude API call failed — narrative skipped. Cause: {}", e.getMessage());
            return null;
        }
    }
}