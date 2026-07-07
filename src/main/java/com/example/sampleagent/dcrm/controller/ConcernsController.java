package com.example.sampleagent.dcrm.controller;

import com.example.sampleagent.dcrm.model.*;
import com.example.sampleagent.dcrm.service.DataConcernService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Data Concerns CRUD and history endpoints — Section 7.2 of the DCRM specification.
 *
 * GET    /api/v1/concerns                  paginated, filterable list
 * POST   /api/v1/concerns                  create new concern
 * GET    /api/v1/concerns/{id}             single concern
 * PATCH  /api/v1/concerns/{id}             update concern fields
 * GET    /api/v1/concerns/{id}/history     phase transition audit trail
 * GET    /api/v1/concerns/{id}/subtasks    all subtasks for a concern
 */
@RestController
@RequestMapping("/api/v1/concerns")
public class ConcernsController {

    private final DataConcernService dataService;

    public ConcernsController(DataConcernService dataService) {
        this.dataService = dataService;
    }

    // ── List (with filtering, sorting, pagination) ─────────────────────────────

    @GetMapping
    public ResponseEntity<Map<String, Object>> listConcerns(
            @RequestParam(required = false) String phase,
            @RequestParam(required = false) String subPhase,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String agingStatus,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int pageSize,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortOrder) {

        Phase phaseEnum = parseEnum(Phase.class, phase);
        SubPhase subPhaseEnum = parseEnum(SubPhase.class, subPhase);
        Priority priorityEnum = parseEnum(Priority.class, priority);
        AgingStatus agingEnum = parseEnum(AgingStatus.class, agingStatus);
        boolean sortDesc = "desc".equalsIgnoreCase(sortOrder);

        List<DataConcern> data = dataService.query(
                phaseEnum, subPhaseEnum, priorityEnum, agingEnum, search,
                page, pageSize, sortBy, sortDesc);

        long totalCount = dataService.countQuery(phaseEnum, subPhaseEnum, priorityEnum, agingEnum, search);
        int totalPages = pageSize > 0 ? (int) Math.ceil((double) totalCount / pageSize) : 1;

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", data);
        response.put("pagination", Map.of(
                "page", page,
                "pageSize", pageSize,
                "totalCount", totalCount,
                "totalPages", totalPages));
        return ResponseEntity.ok(response);
    }

    // ── Create ─────────────────────────────────────────────────────────────────

    @PostMapping
    public ResponseEntity<DataConcern> createConcern(@RequestBody DataConcern concern) {
        DataConcern created = dataService.create(concern);
        return ResponseEntity.ok(created);
    }

    // ── Get by ID ──────────────────────────────────────────────────────────────

    @GetMapping("/{id}")
    public ResponseEntity<DataConcern> getConcern(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(c);
    }

    // ── Update ─────────────────────────────────────────────────────────────────

    @PatchMapping("/{id}")
    public ResponseEntity<DataConcern> updateConcern(
            @PathVariable String id,
            @RequestBody Map<String, Object> updates) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();

        if (updates.containsKey("title")) c.setTitle((String) updates.get("title"));
        if (updates.containsKey("description")) c.setDescription((String) updates.get("description"));
        if (updates.containsKey("assignedTo")) c.setAssignedTo((String) updates.get("assignedTo"));
        if (updates.containsKey("assignmentArea")) c.setAssignmentArea((String) updates.get("assignmentArea"));
        if (updates.containsKey("l0DataDomain")) c.setL0DataDomain((String) updates.get("l0DataDomain"));
        if (updates.containsKey("l1DataDomain")) c.setL1DataDomain((String) updates.get("l1DataDomain"));
        if (updates.containsKey("jiraIssueId")) c.setJiraIssueId((String) updates.get("jiraIssueId"));
        if (updates.containsKey("priority")) {
            try { c.setPriority(Priority.valueOf(updates.get("priority").toString())); }
            catch (IllegalArgumentException ignored) {}
        }

        DataConcern updated = dataService.update(c);
        return ResponseEntity.ok(updated);
    }

    // ── Phase transition history ────────────────────────────────────────────────

    @GetMapping("/{id}/history")
    public ResponseEntity<List<PhaseTransition>> getHistory(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(c.getPhaseHistory());
    }

    // ── Subtasks ───────────────────────────────────────────────────────────────

    @GetMapping("/{id}/subtasks")
    public ResponseEntity<List<Subtask>> getSubtasks(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(dataService.getSubtasksForConcern(id));
    }

    // ── Intake screening result ────────────────────────────────────────────────

    @GetMapping("/{id}/screening")
    public ResponseEntity<Object> getScreeningResult(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();
        IntakeScreeningResult sr = dataService.getScreeningResultForConcern(id);
        if (sr == null) return ResponseEntity.ok(Map.of("status", "not_screened"));
        return ResponseEntity.ok(sr);
    }

    // ── RCA report ────────────────────────────────────────────────────────────

    @GetMapping("/{id}/rca")
    public ResponseEntity<Object> getRcaReport(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();
        RcaReport rca = dataService.getRcaReportForConcern(id);
        if (rca == null) return ResponseEntity.ok(Map.of("status", "no_rca_yet"));
        return ResponseEntity.ok(rca);
    }

    // ── Impact assessment ─────────────────────────────────────────────────────

    @GetMapping("/{id}/impact")
    public ResponseEntity<Object> getImpactAssessment(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();
        ImpactAssessment ia = dataService.getImpactAssessmentForConcern(id);
        if (ia == null) return ResponseEntity.ok(Map.of("status", "no_assessment_yet"));
        return ResponseEntity.ok(ia);
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private <T extends Enum<T>> T parseEnum(Class<T> type, String value) {
        if (value == null || value.isBlank()) return null;
        try { return Enum.valueOf(type, value.toUpperCase().replace(" ", "_").replace("-", "_")); }
        catch (IllegalArgumentException e) { return null; }
    }
}
