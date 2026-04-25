package com.projectpi.bookingservice.controller;

import com.projectpi.bookingservice.entity.Ticket;
import com.projectpi.bookingservice.entity.TicketStatus;
import com.projectpi.bookingservice.repository.TicketRepository;
import com.projectpi.bookingservice.service.QrCodeService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tickets")
public class TicketController {

    private final TicketRepository ticketRepository;
    private final QrCodeService    qrCodeService;

    public TicketController(TicketRepository ticketRepository,
                            QrCodeService qrCodeService) {
        this.ticketRepository = ticketRepository;
        this.qrCodeService    = qrCodeService;
    }

    @GetMapping
    public List<Ticket> getAll() {
        return ticketRepository.findAll();
    }

    @GetMapping("/{id}")
    public Ticket getById(@PathVariable UUID id) {
        return ticketRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Ticket not found"));
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable UUID id) {
        ticketRepository.deleteById(id);
    }

    // ── QR CODE PNG — for direct download ──────────────────────
    /**
     * GET /api/v1/tickets/{id}/qr.png
     * Returns the QR code as a raw PNG image (for download link in email).
     */
    @GetMapping(value = "/{id}/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> getQrPng(@PathVariable UUID id) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Ticket not found"));

        try {
            String qrContent = QrCodeService.buildQrContent(
                    ticket.getId().toString(),
                    ticket.getBooking() != null ? ticket.getBooking().getId().toString() : "N/A",
                    ticket.getSeatNumber(),
                    ticket.getIssuedAt() != null ? ticket.getIssuedAt().toString() : "N/A"
            );
            byte[] png = qrCodeService.generateQrPng(qrContent);
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .header("Content-Disposition",
                            "attachment; filename=\"ticket-" + ticket.getSeatNumber() + ".png\"")
                    .body(png);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    // ── QR CODE HTML PAGE — full-size view with download button ─
    /**
     * GET /api/v1/tickets/{id}/qr
     * Returns a standalone HTML page showing the QR code large (350×350)
     * with a download button for the PNG.
     */
    @GetMapping(value = "/{id}/qr", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> getQrPage(@PathVariable UUID id) {
        Ticket ticket = ticketRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Ticket not found"));

        // Build QR content
        String qrContent = QrCodeService.buildQrContent(
                ticket.getId().toString(),
                ticket.getBooking() != null ? ticket.getBooking().getId().toString() : "N/A",
                ticket.getSeatNumber(),
                ticket.getIssuedAt() != null ? ticket.getIssuedAt().toString() : "N/A"
        );

        // Generate 350×350 QR for the page
        String qrBase64 = "";
        try {
            byte[] png = qrCodeService.generateQrPng(qrContent, 350);
            qrBase64 = Base64.getEncoder().encodeToString(png);
        } catch (Exception e) {
            // page will show error state
        }

        String status = ticket.getStatus() != null ? ticket.getStatus().name() : "UNKNOWN";
        String statusColor = TicketStatus.CANCELLED.name().equals(status) ? "#ef4444" :
                TicketStatus.ISSUED.name().equals(status)    ? "#10b981" : "#6b7280";

        String downloadUrl = "/api/v1/tickets/" + id + "/qr.png";

        String html = buildQrPage(
                ticket.getSeatNumber(),
                ticket.getId().toString(),
                ticket.getBooking() != null ? ticket.getBooking().getId().toString() : "N/A",
                ticket.getIssuedAt() != null ? ticket.getIssuedAt().toString() : "N/A",
                status, statusColor,
                qrBase64, downloadUrl
        );

        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html",
                        java.nio.charset.StandardCharsets.UTF_8))
                .body(html);
    }

    // ── HTML page builder ───────────────────────────────────────
    private String buildQrPage(String seatNumber, String ticketId, String bookingId,
                               String issuedAt, String status, String statusColor,
                               String qrBase64, String downloadUrl) {

        String qrSection = qrBase64.isBlank()
                ? "<p style='color:#ef4444'>QR code generation failed.</p>"
                : "<img src='data:image/png;base64," + qrBase64 + "' "
                + "width='350' height='350' alt='QR Code' "
                + "style='display:block;border-radius:12px;"
                + "box-shadow:0 4px 24px rgba(0,0,0,.15)'/>";

        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8">
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <title>Ticket — Seat %s</title>
              <style>
                * { box-sizing: border-box; margin: 0; padding: 0; }
                body {
                  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Arial, sans-serif;
                  background: linear-gradient(135deg, #4f46e5 0%%, #7c3aed 100%%);
                  min-height: 100vh;
                  display: flex; align-items: center; justify-content: center;
                  padding: 24px;
                }
                .card {
                  background: white; border-radius: 24px; padding: 40px 32px;
                  max-width: 440px; width: 100%%;
                  box-shadow: 0 20px 60px rgba(0,0,0,.25);
                  text-align: center;
                }
                .logo {
                  font-size: 13px; font-weight: 700; letter-spacing: .08em;
                  text-transform: uppercase; color: #7c3aed; margin-bottom: 24px;
                }
                .seat-badge {
                  display: inline-flex; align-items: center; justify-content: center;
                  background: #4f46e5; color: white; border-radius: 50%%;
                  width: 64px; height: 64px; font-size: 22px; font-weight: 800;
                  margin-bottom: 8px;
                }
                .seat-label {
                  font-size: 12px; color: #9ca3af; text-transform: uppercase;
                  letter-spacing: .06em; margin-bottom: 24px;
                }
                .qr-wrapper {
                  display: flex; justify-content: center; margin-bottom: 24px;
                }
                .status-pill {
                  display: inline-block; padding: 4px 14px; border-radius: 99px;
                  font-size: 12px; font-weight: 700; letter-spacing: .04em;
                  background: %s22; color: %s; margin-bottom: 20px;
                }
                .meta { text-align: left; background: #f9f8ff; border-radius: 12px;
                        padding: 16px; margin-bottom: 24px; }
                .meta-row { display: flex; justify-content: space-between;
                            padding: 5px 0; border-bottom: 1px solid #ede9fe; }
                .meta-row:last-child { border-bottom: none; }
                .meta-key { font-size: 12px; color: #9ca3af; }
                .meta-val { font-size: 12px; font-weight: 600; color: #111827;
                            font-family: monospace; max-width: 220px;
                            overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
                .btn-download {
                  display: inline-flex; align-items: center; gap: 8px;
                  background: #4f46e5; color: white; text-decoration: none;
                  padding: 13px 28px; border-radius: 12px; font-size: 15px;
                  font-weight: 600; transition: background .2s;
                }
                .btn-download:hover { background: #4338ca; }
                .hint {
                  margin-top: 20px; font-size: 12px; color: #9ca3af; line-height: 1.6;
                }
              </style>
            </head>
            <body>
              <div class="card">
                <div class="logo">PI Transport</div>

                <div class="seat-badge">%s</div>
                <div class="seat-label">Seat number</div>

                <div class="qr-wrapper">%s</div>

                <div class="status-pill">%s</div>

                <div class="meta">
                  <div class="meta-row">
                    <span class="meta-key">Ticket ID</span>
                    <span class="meta-val">%s</span>
                  </div>
                  <div class="meta-row">
                    <span class="meta-key">Booking ID</span>
                    <span class="meta-val">%s</span>
                  </div>
                  <div class="meta-row">
                    <span class="meta-key">Issued at</span>
                    <span class="meta-val">%s</span>
                  </div>
                </div>

                <a href="%s" download="ticket-%s.png" class="btn-download">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="2" width="16" height="16">
                    <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/>
                    <polyline points="7 10 12 15 17 10"/>
                    <line x1="12" y1="15" x2="12" y2="3"/>
                  </svg>
                  Download QR PNG
                </a>

                <p class="hint">
                  Show this QR code to the driver or scan it at the station turnstile.<br>
                  One scan per boarding — keep this page safe.
                </p>
              </div>
            </body>
            </html>
            """.formatted(
                seatNumber,           // <title>
                statusColor, statusColor,  // status pill background + text
                seatNumber,           // seat badge
                qrSection,            // QR image
                status,               // status pill text
                ticketId,             // meta ticket ID
                bookingId,            // meta booking ID
                issuedAt,             // meta issued at
                downloadUrl,          // download href
                seatNumber            // download filename
        );
    }
}