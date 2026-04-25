package com.projectpi.bookingservice.dto;

import lombok.Builder;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class InsightsResponse {

    // ── KPIs globaux ──────────────────────────────────────
    private long totalBookings;
    private long confirmedBookings;
    private long cancelledBookings;
    private long pendingBookings;
    private long paymentFailedBookings;
    private BigDecimal totalRevenue;
    private BigDecimal cancellationRate;   // % annulations
    private long totalTickets;
    private long cancelledTickets;

    // ── Tendance 7 derniers jours ─────────────────────────
    private List<DailyStats> last7Days;

    // ── Top schedules les plus bookés ─────────────────────
    private List<ScheduleStat> topSchedules;

    // ── Alertes IA détectées ──────────────────────────────
    private List<AiAlert> alerts;

    // ── Inner records ─────────────────────────────────────
    @Data @Builder
    public static class DailyStats {
        private String date;          // "2025-04-25"
        private long bookings;
        private long cancellations;
        private BigDecimal revenue;
    }

    @Data @Builder
    public static class ScheduleStat {
        private Long scheduleId;
        private long totalBookings;
        private long confirmedBookings;
        private BigDecimal revenue;
    }

    @Data @Builder
    public static class AiAlert {
        private String type;      // "HIGH_CANCELLATION_RATE", "DEMAND_SPIKE", etc.
        private String severity;  // "INFO", "WARNING", "DANGER"
        private String message;
        private String detail;
    }
}