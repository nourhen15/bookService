package com.projectpi.bookingservice.dto;

import lombok.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CancelTicketsResponse {

    private UUID bookingId;

    /** Tickets qui ont été annulés avec succès. */
    private List<TicketResponse> cancelledTickets;

    /** Montant remboursé (prix unitaire × nombre de tickets annulés). */
    private BigDecimal refundedAmount;

    /** Nouveau prix total du booking après annulation partielle. */
    private BigDecimal newTotalPrice;

    /** Statut du remboursement retourné par le payment-service. */
    private String refundStatus;

    /** Message informatif (ex: deadline proche, remboursement manuel…). */
    private String message;
}