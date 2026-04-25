package com.projectpi.bookingservice.service;

import com.projectpi.bookingservice.dto.InsightsResponse;
import com.projectpi.bookingservice.dto.InsightsResponse.*;
import com.projectpi.bookingservice.entity.Booking;
import com.projectpi.bookingservice.entity.BookingStatus;
import com.projectpi.bookingservice.entity.TicketStatus;
import com.projectpi.bookingservice.repository.BookingRepository;
import com.projectpi.bookingservice.repository.TicketRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class InsightsService {

    private final BookingRepository bookingRepository;
    private final TicketRepository  ticketRepository;

    public InsightsService(BookingRepository bookingRepository,
                           TicketRepository ticketRepository) {
        this.bookingRepository = bookingRepository;
        this.ticketRepository  = ticketRepository;
    }

    public InsightsResponse compute() {
        List<Booking> all = bookingRepository.findAll();

        // ── KPIs ──────────────────────────────────────────────
        long total     = all.size();
        long confirmed = count(all, BookingStatus.CONFIRMED);
        long cancelled = count(all, BookingStatus.CANCELLED);
        long pending   = count(all, BookingStatus.PENDING);
        long failed    = count(all, BookingStatus.PAYMENT_FAILED);

        BigDecimal revenue = all.stream()
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .map(b -> b.getTotalPrice() != null ? b.getTotalPrice() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal cancellationRate = total == 0 ? BigDecimal.ZERO :
                BigDecimal.valueOf(cancelled * 100.0 / total)
                        .setScale(1, RoundingMode.HALF_UP);

        long totalTickets     = ticketRepository.count();
        long cancelledTickets = ticketRepository.findAll().stream()
                .filter(t -> t.getStatus() == TicketStatus.CANCELLED).count();

        // ── 7 derniers jours ──────────────────────────────────
        List<DailyStats> last7Days = buildLast7Days(all);

        // ── Top schedules ─────────────────────────────────────
        List<ScheduleStat> topSchedules = buildTopSchedules(all);

        // ── Alertes IA ────────────────────────────────────────
        List<AiAlert> alerts = detectAlerts(all, cancellationRate,
                last7Days, topSchedules);

        return InsightsResponse.builder()
                .totalBookings(total)
                .confirmedBookings(confirmed)
                .cancelledBookings(cancelled)
                .pendingBookings(pending)
                .paymentFailedBookings(failed)
                .totalRevenue(revenue)
                .cancellationRate(cancellationRate)
                .totalTickets(totalTickets)
                .cancelledTickets(cancelledTickets)
                .last7Days(last7Days)
                .topSchedules(topSchedules)
                .alerts(alerts)
                .build();
    }

    // ── Tendance 7 jours ──────────────────────────────────────
    private List<DailyStats> buildLast7Days(List<Booking> all) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        List<DailyStats> result = new ArrayList<>();

        for (int i = 6; i >= 0; i--) {
            LocalDate day = LocalDate.now().minusDays(i);
            List<Booking> dayBookings = all.stream()
                    .filter(b -> b.getCreatedAt() != null &&
                            b.getCreatedAt().toLocalDate().equals(day))
                    .collect(Collectors.toList());

            BigDecimal rev = dayBookings.stream()
                    .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                    .map(b -> b.getTotalPrice() != null ? b.getTotalPrice() : BigDecimal.ZERO)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            long dayCancels = dayBookings.stream()
                    .filter(b -> b.getStatus() == BookingStatus.CANCELLED).count();

            result.add(DailyStats.builder()
                    .date(day.format(fmt))
                    .bookings(dayBookings.size())
                    .cancellations(dayCancels)
                    .revenue(rev)
                    .build());
        }
        return result;
    }

    // ── Top 5 schedules ───────────────────────────────────────
    private List<ScheduleStat> buildTopSchedules(List<Booking> all) {
        return all.stream()
                .collect(Collectors.groupingBy(Booking::getScheduleId))
                .entrySet().stream()
                .map(e -> {
                    List<Booking> grp = e.getValue();
                    long conf = grp.stream()
                            .filter(b -> b.getStatus() == BookingStatus.CONFIRMED).count();
                    BigDecimal rev = grp.stream()
                            .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                            .map(b -> b.getTotalPrice() != null ? b.getTotalPrice() : BigDecimal.ZERO)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    return ScheduleStat.builder()
                            .scheduleId(e.getKey())
                            .totalBookings(grp.size())
                            .confirmedBookings(conf)
                            .revenue(rev)
                            .build();
                })
                .sorted(Comparator.comparingLong(ScheduleStat::getTotalBookings).reversed())
                .limit(5)
                .collect(Collectors.toList());
    }

    // ── Détection d'alertes IA ────────────────────────────────
    private List<AiAlert> detectAlerts(List<Booking> all,
                                       BigDecimal cancellationRate,
                                       List<DailyStats> last7Days,
                                       List<ScheduleStat> topSchedules) {
        List<AiAlert> alerts = new ArrayList<>();

        // 1. Taux d'annulation global élevé
        if (cancellationRate.compareTo(BigDecimal.valueOf(30)) > 0) {
            alerts.add(AiAlert.builder()
                    .type("HIGH_CANCELLATION_RATE")
                    .severity("DANGER")
                    .message("Cancellation rate above 30%")
                    .detail(String.format(
                            "%.1f%% of bookings are cancelled. " +
                                    "Consider sending reminders before departure.", cancellationRate))
                    .build());
        } else if (cancellationRate.compareTo(BigDecimal.valueOf(15)) > 0) {
            alerts.add(AiAlert.builder()
                    .type("HIGH_CANCELLATION_RATE")
                    .severity("WARNING")
                    .message("Cancellation rate above 15%")
                    .detail(String.format("%.1f%% cancellation rate detected.", cancellationRate))
                    .build());
        }

        // 2. Pic de demande sur les 2 derniers jours vs moyenne
        if (last7Days.size() >= 3) {
            double avg5 = last7Days.subList(0, 5).stream()
                    .mapToLong(DailyStats::getBookings).average().orElse(0);
            long yesterday = last7Days.get(last7Days.size() - 2).getBookings();
            long today     = last7Days.get(last7Days.size() - 1).getBookings();
            if (avg5 > 0 && (today > avg5 * 2 || yesterday > avg5 * 2)) {
                alerts.add(AiAlert.builder()
                        .type("DEMAND_SPIKE")
                        .severity("INFO")
                        .message("Unusual demand spike detected")
                        .detail(String.format(
                                "Recent bookings (%.0f/day) are 2× above the 5-day average (%.0f/day).",
                                (double)(today + yesterday) / 2, avg5))
                        .build());
            }
        }

        // 3. Schedule surchargé (>50 bookings, faible taux de confirmation)
        for (ScheduleStat s : topSchedules) {
            if (s.getTotalBookings() >= 10) {
                double confRate = (double) s.getConfirmedBookings() / s.getTotalBookings();
                if (confRate < 0.4) {
                    alerts.add(AiAlert.builder()
                            .type("LOW_CONFIRMATION_RATE")
                            .severity("WARNING")
                            .message("Schedule #" + s.getScheduleId() + " has low confirmation rate")
                            .detail(String.format(
                                    "Only %.0f%% of %d bookings confirmed on schedule #%d.",
                                    confRate * 100, s.getTotalBookings(), s.getScheduleId()))
                            .build());
                }
            }
        }

        // 4. Beaucoup de PAYMENT_FAILED
        long failed = all.stream()
                .filter(b -> b.getStatus() == BookingStatus.PAYMENT_FAILED).count();
        if (all.size() > 0 && (double) failed / all.size() > 0.1) {
            alerts.add(AiAlert.builder()
                    .type("HIGH_PAYMENT_FAILURES")
                    .severity("DANGER")
                    .message("High payment failure rate")
                    .detail(String.format(
                            "%d bookings failed payment (%.0f%% of total). " +
                                    "Check payment gateway configuration.",
                            failed, (double) failed / all.size() * 100))
                    .build());
        }

        // 5. Aucune réservation aujourd'hui
        long todayCount = last7Days.isEmpty() ? 0 :
                last7Days.get(last7Days.size() - 1).getBookings();
        if (todayCount == 0 && !all.isEmpty()) {
            alerts.add(AiAlert.builder()
                    .type("NO_BOOKINGS_TODAY")
                    .severity("INFO")
                    .message("No bookings yet today")
                    .detail("No bookings have been created today. " +
                            "This may be normal on weekends or holidays.")
                    .build());
        }

        return alerts;
    }

    private long count(List<Booking> all, BookingStatus status) {
        return all.stream().filter(b -> b.getStatus() == status).count();
    }
}