package com.projectpi.bookingservice.entity;

public enum TicketStatus {
    ISSUED,
    USED,
    EXPIRED,
    CANCELLED   // ticket annulé individuellement (seat management)
}