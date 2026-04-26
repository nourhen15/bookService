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
import java.util.Map;
import java.util.UUID;

/**
 * BookingAnalysisService — version ML réelle
 *
 * Remplace les règles if/else par un appel HTTP au microservice Python/XGBoost
 * entraîné sur des données synthétiques de réservations PI Transport.
 *
 * Flux :
 *  1. Récupère booking + historique utilisateur + données fleet
 *  2. Appelle POST http://ml-service:5001/predict  → score XGBoost
 *  3. Calcule la deadline de cancellation à partir du score ML
 *  4. Appelle Claude API pour générer une narrative humaine (optionnel)
 *  5. Retourne BookingAnalysisResponse complet
 */
@Service
public class BookingAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(BookingAnalysisService.class);

    // Deadline bounds (heures)
    private static final long MIN_DEADLINE_HOURS  = 2;
    private static final long BASE_DEADLINE_HOURS = 24;
    private static final long MAX_DEADLINE_HOURS  = 72;

    private static final int DEFAULT_BUS_CAPACITY = 40;

    private final BookingRepository bookingRepository;
    private final FleetClient       fleetClient;
    private final ObjectMapper      objectMapper = new ObjectMapper();
    private final HttpClient        httpClient   = HttpClient.newHttpClient();

    /** URL du microservice ML Python (override dans application.yml) */
    @Value("${ml.service.url:http://localhost:5001}")
    private String mlServiceUrl;

    /** Clé Anthropic pour la narrative IA (optionnel) */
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

        // ── 1. Historique utilisateur ──────────────────────────
        List<Booking> userHistory      = bookingRepository.findByUserId(userId);
        int           totalBookings    = userHistory.size();
        int           cancelledBookings = (int) userHistory.stream()
                .filter(b -> b.getStatus() == BookingStatus.CANCELLED).count();
        double cancellationRate = totalBookings > 0
                ? (double) cancelledBookings / totalBookings : 0.0;

        // ── 2. Données fleet ───────────────────────────────────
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
                    log.warn("Bus {} inaccessible — capacité par défaut. Cause: {}",
                            schedule.getBusId(), busEx.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Schedule {} inaccessible — fallbacks utilisés. Cause: {}",
                    booking.getScheduleId(), e.getMessage());
        }

        int occupancyPercent = (int) Math.round(
                100.0 * (busCapacity - availableSeats) / busCapacity);
        occupancyPercent = Math.max(0, Math.min(100, occupancyPercent));

        int isNewUser = (totalBookings <= 2) ? 1 : 0;
        double ticketPrice = booking.getTotalPrice() != null
                ? booking.getTotalPrice().doubleValue() : 25.0;

        // ── 3. Appel ML Service (XGBoost) ─────────────────────
        MlPrediction mlResult = callMlService(
                totalBookings, cancelledBookings, cancellationRate,
                hoursUntilDep, ticketPrice, occupancyPercent, isNewUser
        );

        double       score     = mlResult.score;
        String       riskStr   = mlResult.riskLevel;
        String       confidence = mlResult.confidence;

        BookingAnalysisResponse.RiskLevel risk;
        try {
            risk = BookingAnalysisResponse.RiskLevel.valueOf(riskStr);
        } catch (IllegalArgumentException e) {
            // fallback si le service ML renvoie quelque chose d'inattendu
            if (score >= 0.60)      risk = BookingAnalysisResponse.RiskLevel.HIGH;
            else if (score >= 0.30) risk = BookingAnalysisResponse.RiskLevel.MEDIUM;
            else                    risk = BookingAnalysisResponse.RiskLevel.LOW;
        }

        // ── 4. Construire les raisons lisibles ─────────────────
        List<String> noShowReasons = buildNoShowReasons(
                cancellationRate, cancelledBookings, totalBookings,
                hoursUntilDep, ticketPrice, isNewUser, score, confidence
        );

        // ── 5. Deadline de cancellation (basée sur le score ML) ─
        long[]       deadlineResult  = computeDeadline(
                score, occupancyPercent, cancellationRate, totalBookings, hoursUntilDep);
        long         deadlineHours   = deadlineResult[0];
        List<String> deadlineReasons = buildDeadlineReasons(
                score, occupancyPercent, cancellationRate, totalBookings, hoursUntilDep);

        LocalDateTime deadlineExpiresAt =
                (schedule != null && schedule.getDepartureTime() != null)
                        ? schedule.getDepartureTime().minusHours(deadlineHours)
                        : LocalDateTime.now().plusHours(deadlineHours);

        // ── 6. Narrative Claude AI (optionnel) ─────────────────
        String aiNarrative = generateAiNarrative(
                risk, score, noShowReasons, deadlineHours, deadlineReasons,
                occupancyPercent, totalBookings, cancelledBookings, ticketPrice, confidence
        );

        // ── 7. Réponse finale ──────────────────────────────────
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

    // ── Appel HTTP vers le ML Service Python ───────────────────
    private MlPrediction callMlService(int totalBookings, int cancelledBookings,
                                       double cancellationRate, long hoursUntilDep,
                                       double ticketPrice, int busOccupancy, int isNewUser) {
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "total_bookings",     totalBookings,
                    "cancelled_bookings", cancelledBookings,
                    "cancellation_rate",  cancellationRate,
                    "hours_until_dep",    hoursUntilDep,
                    "ticket_price",       ticketPrice,
                    "bus_occupancy",      busOccupancy,
                    "is_new_user",        isNewUser
            ));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(mlServiceUrl + "/predict"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                log.error("ML Service returned HTTP {}: {}", response.statusCode(), response.body());
                return fallbackPrediction(cancellationRate, hoursUntilDep, ticketPrice, isNewUser);
            }

            JsonNode root       = objectMapper.readTree(response.body());
            double   score      = root.path("no_show_score").asDouble(0.2);
            String   riskLevel  = root.path("risk_level").asText("LOW");
            String   confidence = root.path("confidence").asText("medium");

            log.info("ML prediction: score={}, risk={}, confidence={}", score, riskLevel, confidence);
            return new MlPrediction(score, riskLevel, confidence);

        } catch (Exception e) {
            log.warn("ML Service inaccessible — fallback heuristique. Cause: {}", e.getMessage());
            return fallbackPrediction(cancellationRate, hoursUntilDep, ticketPrice, isNewUser);
        }
    }

    /**
     * Fallback si le ML Service est down :
     * Heuristique simple (pas de if/else dur — formule continue).
     */
    private MlPrediction fallbackPrediction(double cancellationRate, long hoursUntilDep,
                                            double ticketPrice, int isNewUser) {
        double score = 0.10
                + cancellationRate * 0.45
                + (hoursUntilDep > 168 ? 0.15 : hoursUntilDep > 72 ? 0.08 : 0.0)
                + (ticketPrice < 15 ? 0.18 : ticketPrice < 30 ? 0.08 : 0.0)
                + isNewUser * 0.12;
        score = Math.min(0.95, Math.max(0.02, score));

        String risk = score >= 0.60 ? "HIGH" : score >= 0.30 ? "MEDIUM" : "LOW";
        return new MlPrediction(score, risk, "low");   // confiance faible (pas de ML)
    }

    /** Record interne pour le résultat ML */
    private record MlPrediction(double score, String riskLevel, String confidence) {}

    // ── Deadline de cancellation ────────────────────────────────
    private long[] computeDeadline(double score, int occupancyPercent,
                                   double cancellationRate, int totalBookings,
                                   long hoursUntilDep) {
        long deadline = BASE_DEADLINE_HOURS;

        // Score ML élevé → deadline plus stricte
        if (score >= 0.60) {
            deadline = Math.max(MIN_DEADLINE_HOURS, deadline - 16);
        } else if (score >= 0.30) {
            deadline = Math.max(MIN_DEADLINE_HOURS, deadline - 8);
        }

        // Bus très plein → deadline plus stricte
        if (occupancyPercent >= 85) {
            deadline = Math.max(MIN_DEADLINE_HOURS, deadline - 8);
        }

        // Utilisateur fiable → bonus
        if (cancellationRate == 0.0 && totalBookings >= 3) {
            deadline = Math.min(MAX_DEADLINE_HOURS, deadline + 24);
        }

        // Départ imminent → ajustement
        if (hoursUntilDep > 0 && hoursUntilDep < deadline) {
            deadline = Math.max(MIN_DEADLINE_HOURS, hoursUntilDep / 2);
        }

        return new long[]{deadline};
    }

    private List<String> buildNoShowReasons(double cancellationRate, int cancelled,
                                            int total, long hoursUntilDep,
                                            double ticketPrice, int isNewUser,
                                            double score, String confidence) {
        List<String> reasons = new ArrayList<>();

        if (cancellationRate > 0.4)
            reasons.add("Annulé " + cancelled + " / " + total
                    + " réservations passées (" + (int)(cancellationRate * 100) + "%)");

        if (hoursUntilDep > 168)
            reasons.add("Réservé " + (hoursUntilDep / 24) + " jours avant le départ");

        if (ticketPrice < 15)
            reasons.add("Billet < 15 TND — faible engagement financier");

        if (isNewUser == 1)
            reasons.add("Nouvel utilisateur — historique limité");

        if (reasons.isEmpty())
            reasons.add("Bon historique — voyageur fiable");

        reasons.add(String.format("Score XGBoost : %.0f%% (confiance modèle : %s)",
                score * 100, confidence));

        return reasons;
    }

    private List<String> buildDeadlineReasons(double score, int occupancyPercent,
                                              double cancellationRate, int totalBookings,
                                              long hoursUntilDep) {
        List<String> reasons = new ArrayList<>();

        if (score >= 0.60)
            reasons.add("Risque no-show élevé détecté par le modèle ML");
        else if (score >= 0.30)
            reasons.add("Risque no-show modéré détecté par le modèle ML");
        else
            reasons.add("Faible risque no-show — délai généreux accordé");

        if (occupancyPercent >= 85)
            reasons.add("Bus à " + occupancyPercent + "% — forte demande");

        if (cancellationRate == 0.0 && totalBookings >= 3)
            reasons.add("Zéro annulation sur " + totalBookings
                    + " réservations — bonus voyageur de confiance");

        if (hoursUntilDep < BASE_DEADLINE_HOURS && hoursUntilDep > 0)
            reasons.add("Départ imminent — délai ajusté automatiquement");

        return reasons;
    }

    // ── Narrative Claude AI (optionnel) ─────────────────────────
    private String generateAiNarrative(BookingAnalysisResponse.RiskLevel risk,
                                       double score,
                                       List<String> noShowReasons,
                                       long deadlineHours,
                                       List<String> deadlineReasons,
                                       int occupancyPercent,
                                       int totalBookings,
                                       int cancelledBookings,
                                       double ticketPrice,
                                       String mlConfidence) {
        if (anthropicApiKey == null || anthropicApiKey.isBlank()) {
            log.info("Clé Anthropic non configurée — narrative IA ignorée");
            return null;
        }

        String prompt = String.format("""
                Tu es un assistant de réservation pour PI Transport, une compagnie de bus tunisienne.
                Écris exactement 2 phrases courtes (max 30 mots chacune) — pas de markdown, pas de listes.
                Phrase 1 : profil de fiabilité du voyageur.
                Phrase 2 : pourquoi le délai d'annulation est de %dh avant départ.

                Contexte (généré par modèle XGBoost entraîné) :
                - Risque no-show : %s (score ML : %d%%, confiance modèle : %s)
                - Raisons : %s
                - Délai annulation : %dh avant départ
                - Raisons délai : %s
                - Occupation bus : %d%%
                - Historique : %d annulations sur %d réservations
                - Prix billet : %.2f TND
                """,
                deadlineHours,
                risk.name(), (int)(score * 100), mlConfidence,
                String.join("; ", noShowReasons),
                deadlineHours,
                String.join("; ", deadlineReasons),
                occupancyPercent,
                cancelledBookings, totalBookings,
                ticketPrice);

        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "model", "claude-sonnet-4-20250514",
                    "max_tokens", 120,
                    "messages", List.of(Map.of("role", "user", "content", prompt))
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
            log.info("Narrative Claude générée pour la réservation analysée");
            return narrative;

        } catch (Exception e) {
            log.warn("Appel Claude API échoué — narrative ignorée. Cause: {}", e.getMessage());
            return null;
        }
    }
}