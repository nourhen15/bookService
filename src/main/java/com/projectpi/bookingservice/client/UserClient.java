package com.projectpi.bookingservice.client;

import com.projectpi.bookingservice.client.dto.UserDTO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

/**
 * Internal Feign client to fetch user info (email, username) from auth-service.
 * Calls the internal endpoint that is blocked by the gateway for external traffic.
 */
@FeignClient(name = "auth-service")
public interface UserClient {

    @GetMapping("/internal/users/{id}")
    UserDTO getUserById(@PathVariable UUID id);
}