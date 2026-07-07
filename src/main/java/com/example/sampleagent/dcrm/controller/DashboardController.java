package com.example.sampleagent.dcrm.controller;

import com.example.sampleagent.dcrm.model.DashboardMetrics;
import com.example.sampleagent.dcrm.service.DashboardService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Dashboard & Analytics endpoints — Section 7.4 of the DCRM specification.
 *
 * GET /api/v1/dashboard/metrics          — KPI snapshot (KPI cards)
 * GET /api/v1/dashboard/phase-distribution — Phase bar chart data
 * GET /api/v1/dashboard/aging            — Aging breakdown by status
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/metrics")
    public ResponseEntity<DashboardMetrics> getMetrics() {
        return ResponseEntity.ok(dashboardService.buildMetrics());
    }

    @GetMapping("/phase-distribution")
    public ResponseEntity<Map<String, Long>> getPhaseDistribution() {
        return ResponseEntity.ok(dashboardService.phaseDistribution());
    }

    @GetMapping("/aging")
    public ResponseEntity<Map<String, Long>> getAgingBreakdown() {
        return ResponseEntity.ok(dashboardService.agingBreakdown());
    }
}
