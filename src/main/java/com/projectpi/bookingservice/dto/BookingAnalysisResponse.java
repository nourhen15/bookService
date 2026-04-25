package com.projectpi.bookingservice.dto;

import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BookingAnalysisResponse {

    // ── No-Show Risk ──────────────────────────────────────────────
    public enum RiskLevel { LOW, MEDIUM, HIGH }

    private RiskLevel    noShowRisk;        // LOW / MEDIUM / HIGH
    private double       noShowScore;       // 0.0 → 1.0
    private List<String> noShowReasons;

    // ── Smart Cancellation Deadline ───────────────────────────────
    private long          recommendedDeadlineHours;
    private LocalDateTime deadlineExpiresAt;
    private List<String>  deadlineReasons;

    // ── Claude AI narrative (real LLM — null if API key not set) ──
    private String aiNarrative;

    // ── Raw context exposed to frontend ───────────────────────────
    private int        userTotalBookings;
    private int        userCancelledBookings;
    private int        busOccupancyPercent;   // 0-100
    private long       hoursUntilDeparture;
    private BigDecimal ticketPrice;
}