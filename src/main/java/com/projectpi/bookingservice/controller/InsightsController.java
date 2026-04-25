package com.projectpi.bookingservice.controller;

import com.projectpi.bookingservice.dto.InsightsResponse;
import com.projectpi.bookingservice.service.InsightsService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/insights")
public class InsightsController {

    private final InsightsService insightsService;

    public InsightsController(InsightsService insightsService) {
        this.insightsService = insightsService;
    }

    @GetMapping
    public ResponseEntity<InsightsResponse> getInsights() {
        return ResponseEntity.ok(insightsService.compute());
    }
}