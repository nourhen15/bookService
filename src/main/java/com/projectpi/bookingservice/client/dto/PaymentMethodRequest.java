package com.projectpi.bookingservice.client.dto;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentMethodRequest {
    private String type;        // CREDIT_CARD, DEBIT_CARD, MOBILE
    private String lastFour;    // last 4 digits, exactly 4 chars
    private String brand;       // VISA, MASTERCARD, etc.
    private Integer expiryMonth;
    private Integer expiryYear;
    private String country;     // ISO country code e.g. TN
}
