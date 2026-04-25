package com.projectpi.bookingservice.service;

import com.projectpi.bookingservice.client.UserClient;
import com.projectpi.bookingservice.client.dto.UserDTO;
import com.projectpi.bookingservice.entity.Booking;
import com.projectpi.bookingservice.entity.Ticket;
import com.projectpi.bookingservice.entity.TicketStatus;
import jakarta.activation.DataHandler;
import jakarta.mail.*;
import jakarta.mail.internet.*;
import jakarta.mail.util.ByteArrayDataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class TicketEmailService {

    private final JavaMailSender mailSender;
    private final QrCodeService  qrCodeService;
    private final UserClient     userClient;

    @Value("${spring.mail.username}")
    private String fromAddress;

    @Value("${ticket.mail.from-name:PI Transport}")
    private String fromName;

    /**
     * Base URL of the gateway — used to build clickable QR page links in the email.
     * Override in application.yml: ticket.mail.gateway-url=http://your-server:9090
     */
    @Value("${ticket.mail.gateway-url:http://localhost:9090}")
    private String gatewayUrl;

    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("EEE, MMM d yyyy · HH:mm");

    // ── Public entry point ──────────────────────────────────────
    public void sendTickets(Booking booking, UUID userId)
            throws MessagingException, UnsupportedEncodingException {

        // 1. Fetch user
        UserDTO user;
        try {
            user = userClient.getUserById(userId);
        } catch (Exception e) {
            log.error("Cannot fetch user {} from auth-service", userId, e);
            throw new RuntimeException("Could not retrieve user email. Please try again.");
        }

        if (user.getEmail() == null || user.getEmail().isBlank()) {
            throw new RuntimeException("No email address on file for this account.");
        }

        // 2. Filter ISSUED tickets
        List<Ticket> activeTickets = booking.getTickets().stream()
                .filter(t -> t.getStatus() == TicketStatus.ISSUED)
                .collect(Collectors.toList());

        if (activeTickets.isEmpty()) {
            throw new IllegalStateException("No active tickets to send for this booking.");
        }

        // 3. Generate QR PNGs (300×300 for email inline, attached as files too)
        List<byte[]> qrPngs = new ArrayList<>();
        for (Ticket ticket : activeTickets) {
            String content = QrCodeService.buildQrContent(
                    ticket.getId().toString(),
                    booking.getId().toString(),
                    ticket.getSeatNumber(),
                    ticket.getIssuedAt() != null ? ticket.getIssuedAt().toString() : "N/A"
            );
            try {
                qrPngs.add(qrCodeService.generateQrPng(content, 300));
            } catch (Exception e) {
                log.error("QR generation failed for ticket {}", ticket.getId(), e);
                qrPngs.add(null);
            }
        }

        // 4. Build HTML rows — each ticket card is a link to the QR page
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < activeTickets.size(); i++) {
            Ticket t = activeTickets.get(i);
            String issuedAt  = t.getIssuedAt() != null ? t.getIssuedAt().format(DATE_FMT) : "N/A";
            String qrPageUrl = gatewayUrl + "/api/v1/tickets/" + t.getId() + "/qr";
            String pngUrl    = gatewayUrl + "/api/v1/tickets/" + t.getId() + "/qr.png";
            rows.append(buildTicketRow(t.getSeatNumber(), t.getId().toString(),
                    issuedAt, i, qrPageUrl, pngUrl));
        }

        String htmlBody = buildEmailHtml(
                user.getUsername() != null ? user.getUsername() : user.getEmail(),
                booking.getId().toString(),
                activeTickets.size(),
                booking.getTotalPrice() != null ? booking.getTotalPrice().toString() : "N/A",
                rows.toString()
        );

        // 5. Assemble MIME: multipart/mixed
        //    ├── multipart/related (HTML + inline QR images via CID)
        //    └── image/png attachments (one per ticket — downloadable)
        MimeMessage message = mailSender.createMimeMessage();
        message.setFrom(new InternetAddress(fromAddress, fromName, "UTF-8"));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(user.getEmail()));
        message.setSubject("Your tickets \u2014 Booking #"
                + booking.getId().toString().substring(0, 8).toUpperCase(), "UTF-8");

        // multipart/related: HTML body + inline QR images
        MimeMultipart related = new MimeMultipart("related");

        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent(htmlBody, "text/html; charset=UTF-8");
        related.addBodyPart(htmlPart);

        for (int i = 0; i < activeTickets.size(); i++) {
            byte[] png = qrPngs.get(i);
            if (png == null) continue;
            MimeBodyPart imgPart = new MimeBodyPart();
            imgPart.setDataHandler(new DataHandler(
                    new ByteArrayDataSource(png, "image/png")));
            imgPart.setHeader("Content-ID", "<qr_" + i + ">");
            imgPart.setDisposition(MimeBodyPart.INLINE);
            related.addBodyPart(imgPart);
        }

        // Wrap related in a body part
        MimeBodyPart relatedWrapper = new MimeBodyPart();
        relatedWrapper.setContent(related);

        // multipart/mixed: related + PNG attachments
        MimeMultipart mixed = new MimeMultipart("mixed");
        mixed.addBodyPart(relatedWrapper);

        // PNG attachments — one per ticket, named "ticket-SEAT.png"
        for (int i = 0; i < activeTickets.size(); i++) {
            byte[] png = qrPngs.get(i);
            if (png == null) continue;
            Ticket t = activeTickets.get(i);
            MimeBodyPart attachment = new MimeBodyPart();
            attachment.setDataHandler(new DataHandler(
                    new ByteArrayDataSource(png, "image/png")));
            attachment.setFileName("ticket-" + t.getSeatNumber() + ".png");
            attachment.setDisposition(MimeBodyPart.ATTACHMENT);
            mixed.addBodyPart(attachment);
        }

        message.setContent(mixed);
        mailSender.send(message);

        log.info("Tickets email sent to {} for booking {} ({} tickets, {} attachments)",
                user.getEmail(), booking.getId(), activeTickets.size(),
                qrPngs.stream().filter(p -> p != null).count());
    }

    // ── HTML builders ───────────────────────────────────────────
    private String buildEmailHtml(String username, String bookingId,
                                  int ticketCount, String totalPrice,
                                  String ticketRowsHtml) {
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="UTF-8">
              <style>
                body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Arial,sans-serif;
                     background:#f5f3ff;margin:0;padding:24px;color:#1f2937}
                .card{background:white;border-radius:16px;max-width:600px;margin:0 auto;
                      overflow:hidden;box-shadow:0 4px 24px rgba(0,0,0,.08)}
                .header{background:linear-gradient(135deg,#4f46e5 0%%,#7c3aed 100%%);
                        padding:32px;color:white}
                .header h1{margin:0 0 8px;font-size:22px;font-weight:700}
                .header p{margin:0;opacity:.85;font-size:14px}
                .meta{background:#faf9ff;border-bottom:1px solid #ede9fe;padding:16px 32px}
                .meta table{border-collapse:collapse;width:100%%}
                .meta td{padding:4px 24px 4px 0;vertical-align:top}
                .meta-label{font-size:11px;text-transform:uppercase;
                            letter-spacing:.06em;color:#9ca3af;display:block}
                .meta-value{font-size:15px;font-weight:600;color:#111827}
                .tickets{padding:24px 32px}
                .ticket-link{text-decoration:none;color:inherit;display:block;
                             margin-bottom:16px}
                .ticket{border:1px solid #ede9fe;border-radius:12px;overflow:hidden;
                        transition:box-shadow .2s}
                .ticket:hover{box-shadow:0 4px 16px rgba(79,70,229,.15)}
                .ticket table{border-collapse:collapse;width:100%%}
                .t-left{background:#4f46e5;color:white;padding:20px 14px;
                        text-align:center;width:72px;vertical-align:middle}
                .seat-label{font-size:10px;opacity:.75;text-transform:uppercase;
                            letter-spacing:.05em;display:block}
                .seat-num{font-size:24px;font-weight:800;display:block}
                .t-mid{padding:16px;vertical-align:middle}
                .tid{font-size:11px;color:#6b7280;font-family:monospace;word-break:break-all}
                .issued{font-size:12px;color:#9ca3af;margin-top:4px}
                .view-hint{font-size:11px;color:#7c3aed;margin-top:6px;font-weight:600}
                .t-qr{padding:12px;text-align:center;width:114px;
                      border-left:1px solid #ede9fe;vertical-align:middle}
                .t-qr img{width:90px;height:90px;display:block;
                          border-radius:6px;margin:0 auto}
                .attach-note{padding:0 32px 20px;font-size:12px;color:#6b7280;
                             background:white}
                .footer{background:#faf9ff;border-top:1px solid #ede9fe;
                        padding:20px 32px;font-size:12px;color:#9ca3af;text-align:center}
              </style>
            </head>
            <body>
              <div class="card">
                <div class="header">
                  <h1>&#127903; Your tickets are ready</h1>
                  <p>Hello %s &mdash; here are your tickets for booking #%s</p>
                </div>
                <div class="meta">
                  <table><tr>
                    <td>
                      <span class="meta-label">Tickets</span>
                      <span class="meta-value">%d seats</span>
                    </td>
                    <td>
                      <span class="meta-label">Total paid</span>
                      <span class="meta-value">%s TND</span>
                    </td>
                  </tr></table>
                </div>
                <div class="tickets">%s</div>
                <div class="attach-note">
                  &#128206; QR codes are also attached as PNG files to this email.
                </div>
                <div class="footer">
                  Click any ticket to open the full-size QR code page and download it.<br>
                  Show the QR at the bus station to board. Do not reply to this email.
                </div>
              </div>
            </body>
            </html>
            """.formatted(username,
                bookingId.substring(0, 8).toUpperCase(),
                ticketCount, totalPrice, ticketRowsHtml);
    }

    private String buildTicketRow(String seatNumber, String ticketId,
                                  String issuedAt, int index,
                                  String qrPageUrl, String pngUrl) {
        return """
            <a href="%s" class="ticket-link" target="_blank">
              <div class="ticket">
                <table><tr>
                  <td class="t-left">
                    <span class="seat-label">Seat</span>
                    <span class="seat-num">%s</span>
                  </td>
                  <td class="t-mid">
                    <div class="tid">%s</div>
                    <div class="issued">Issued %s</div>
                    <div class="view-hint">&#128269; Click to view &amp; download QR</div>
                  </td>
                  <td class="t-qr">
                    <img src="cid:qr_%d" width="90" height="90" alt="QR Seat %s"/>
                  </td>
                </tr></table>
              </div>
            </a>
            """.formatted(qrPageUrl, seatNumber, ticketId, issuedAt, index, seatNumber);
    }
}