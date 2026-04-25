package com.projectpi.bookingservice.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.*;

import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CancelTicketsRequest {

    @NotEmpty(message = "At least one ticket ID must be provided")
    private List<UUID> ticketIds;
}