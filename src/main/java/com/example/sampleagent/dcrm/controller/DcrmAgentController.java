package com.example.sampleagent.dcrm.controller;

import com.example.sampleagent.dcrm.model.AgentMessage;
import com.example.sampleagent.dcrm.model.DataConcern;
import com.example.sampleagent.dcrm.service.AgentMessageBus;
import com.example.sampleagent.dcrm.service.DataConcernService;
import com.example.sampleagent.dcrm.service.ImpactAssessmentAgent;
import com.example.sampleagent.dcrm.service.IntakeAgent;
import com.example.sampleagent.dcrm.service.OrchestratorAgent;
import com.example.sampleagent.dcrm.service.RcaAgent;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * DCRM Agent trigger endpoints — Section 7.3 of the DCRM specification.
 *
 * POST /api/v1/concerns/{id}/intake          trigger AGT-002 (Intake Agent) — blocking
 * GET  /api/v1/concerns/{id}/intake/stream   streaming SSE
 * POST /api/v1/concerns/{id}/orchestrate     trigger AGT-001 (Orchestrator) — blocking
 * GET  /api/v1/concerns/{id}/orchestrate/stream  streaming SSE
 * POST /api/v1/concerns/{id}/rca             trigger AGT-003 (RCA Agent) — blocking
 * GET  /api/v1/concerns/{id}/rca/stream      streaming SSE
 * POST /api/v1/concerns/{id}/impact          trigger AGT-004 (Impact Assessment Agent) — blocking
 * GET  /api/v1/concerns/{id}/impact/stream   streaming SSE
 * POST /api/v1/concerns/{id}/run-full-pipeline  runs Intake → Orch → RCA → Orch → Impact → Orch
 * GET  /api/v1/agents                        list agents and queue depths
 * GET  /api/v1/agents/messages               recent inter-agent message log
 * GET  /api/v1/agents/messages/{concernId}   messages for a specific concern
 */
@RestController
@RequestMapping("/api/v1")
public class DcrmAgentController {

    private final IntakeAgent intakeAgent;
    private final OrchestratorAgent orchestratorAgent;
    private final RcaAgent rcaAgent;
    private final ImpactAssessmentAgent impactAgent;
    private final DataConcernService dataService;
    private final AgentMessageBus messageBus;

    public DcrmAgentController(IntakeAgent intakeAgent,
                                OrchestratorAgent orchestratorAgent,
                                RcaAgent rcaAgent,
                                ImpactAssessmentAgent impactAgent,
                                DataConcernService dataService,
                                AgentMessageBus messageBus) {
        this.intakeAgent = intakeAgent;
        this.orchestratorAgent = orchestratorAgent;
        this.rcaAgent = rcaAgent;
        this.impactAgent = impactAgent;
        this.dataService = dataService;
        this.messageBus = messageBus;
    }

    // ── Intake Agent (AGT-002) — blocking ─────────────────────────────────────

    /**
     * Triggers the Intake Screening Agent for a concern.
     * Claude will: validate metadata, classify domain, check duplicates,
     * calculate SLA, and record PASS or RETURN result. Sends a
     * PHASE_TRANSITION_REQUEST to the Orchestrator on PASS.
     */
    @PostMapping("/concerns/{id}/intake")
    public ResponseEntity<Map<String, Object>> triggerIntake(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();

        String result = intakeAgent.screenConcern(id);

        DataConcern updated = dataService.getById(id);
        return ResponseEntity.ok(Map.of(
                "concernId", id,
                "agentId", "AGT-002",
                "analysis", result,
                "phase", updated.getPhase().label,
                "subPhase", updated.getSubPhase().label,
                "status", updated.getStatus().name(),
                "screeningResultId", updated.getIntakeScreeningId() != null
                        ? updated.getIntakeScreeningId() : "pending"));
    }

    // ── Intake Agent (AGT-002) — streaming SSE ────────────────────────────────

    @GetMapping(value = "/concerns/{id}/intake/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamIntake(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) {
            SseEmitter emitter = new SseEmitter();
            try { emitter.send(SseEmitter.event().data("error: concern not found")); }
            catch (IOException ignored) {}
            emitter.complete();
            return emitter;
        }

        SseEmitter emitter = new SseEmitter(180_000L);
        Thread.ofVirtual().start(() -> {
            try {
                emitter.send(SseEmitter.event()
                        .data("[AGT-002] Starting intake screening for concern: " + id + "\n\n"));

                intakeAgent.streamScreening(id, chunk -> {
                    try { emitter.send(SseEmitter.event().data(chunk)); }
                    catch (IOException e) { emitter.completeWithError(e); }
                });

                DataConcern updated = dataService.getById(id);
                emitter.send(SseEmitter.event().data(
                        "\n\n---\n**Intake screening complete.** " +
                        "Sub-phase: " + updated.getSubPhase().label +
                        " | Status: " + updated.getStatus().name()));
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    // ── Orchestrator Agent (AGT-001) — blocking ───────────────────────────────

    /**
     * Triggers the Orchestrator to evaluate the current agent output for a concern
     * and decide: APPROVE transition | REQUEST REVISION | ESCALATE to human.
     */
    @PostMapping("/concerns/{id}/orchestrate")
    public ResponseEntity<Map<String, Object>> triggerOrchestrator(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();

        String result = orchestratorAgent.processTransitionRequest(id);

        DataConcern updated = dataService.getById(id);
        return ResponseEntity.ok(Map.of(
                "concernId", id,
                "agentId", "AGT-001",
                "analysis", result,
                "phase", updated.getPhase().label,
                "subPhase", updated.getSubPhase().label,
                "status", updated.getStatus().name(),
                "phaseTransitions", updated.getPhaseHistory().size()));
    }

    // ── Orchestrator Agent (AGT-001) — streaming SSE ─────────────────────────

    @GetMapping(value = "/concerns/{id}/orchestrate/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamOrchestrate(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) {
            SseEmitter emitter = new SseEmitter();
            try { emitter.send(SseEmitter.event().data("error: concern not found")); }
            catch (IOException ignored) {}
            emitter.complete();
            return emitter;
        }

        SseEmitter emitter = new SseEmitter(180_000L);
        Thread.ofVirtual().start(() -> {
            try {
                emitter.send(SseEmitter.event()
                        .data("[AGT-001] Orchestrator processing transition request for concern: " + id + "\n\n"));

                orchestratorAgent.streamProcessing(id, chunk -> {
                    try { emitter.send(SseEmitter.event().data(chunk)); }
                    catch (IOException e) { emitter.completeWithError(e); }
                });

                DataConcern updated = dataService.getById(id);
                emitter.send(SseEmitter.event().data(
                        "\n\n---\n**Orchestration complete.** " +
                        "Phase: " + updated.getPhase().label +
                        " | Status: " + updated.getStatus().name() +
                        " | Transitions: " + updated.getPhaseHistory().size()));
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    // ── Full pipeline (Intake → Orchestrator in one call) ─────────────────────

    /**
     * Convenience endpoint: runs Intake Agent then immediately passes result
     * to the Orchestrator, completing the full Intake → RCA transition in one request.
     */
    @PostMapping("/concerns/{id}/run-intake-pipeline")
    public ResponseEntity<Map<String, Object>> runIntakePipeline(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();

        String intakeResult = intakeAgent.screenConcern(id);
        String orchestratorResult = orchestratorAgent.processTransitionRequest(id);

        DataConcern updated = dataService.getById(id);
        return ResponseEntity.ok(Map.of(
                "concernId", id,
                "intakeAgentResult", intakeResult,
                "orchestratorResult", orchestratorResult,
                "finalPhase", updated.getPhase().label,
                "finalSubPhase", updated.getSubPhase().label,
                "finalStatus", updated.getStatus().name(),
                "phaseTransitions", updated.getPhaseHistory().size(),
                "screeningResultId", updated.getIntakeScreeningId() != null
                        ? updated.getIntakeScreeningId() : "none"));
    }

    // ── RCA Agent (AGT-003) — blocking ────────────────────────────────────────

    @PostMapping("/concerns/{id}/rca")
    public ResponseEntity<Map<String, Object>> triggerRca(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();

        String result = rcaAgent.performRca(id);

        DataConcern updated = dataService.getById(id);
        return ResponseEntity.ok(Map.of(
                "concernId", id,
                "agentId", "AGT-003",
                "analysis", result,
                "phase", updated.getPhase().label,
                "subPhase", updated.getSubPhase().label,
                "status", updated.getStatus().name(),
                "rcaReportId", updated.getRcaId() != null ? updated.getRcaId() : "pending"));
    }

    // ── RCA Agent (AGT-003) — streaming SSE ──────────────────────────────────

    @GetMapping(value = "/concerns/{id}/rca/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRca(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) {
            SseEmitter emitter = new SseEmitter();
            try { emitter.send(SseEmitter.event().data("error: concern not found")); }
            catch (IOException ignored) {}
            emitter.complete();
            return emitter;
        }

        SseEmitter emitter = new SseEmitter(180_000L);
        Thread.ofVirtual().start(() -> {
            try {
                emitter.send(SseEmitter.event()
                        .data("[AGT-003] Starting root cause analysis for concern: " + id + "\n\n"));

                rcaAgent.streamRca(id, chunk -> {
                    try { emitter.send(SseEmitter.event().data(chunk)); }
                    catch (IOException e) { emitter.completeWithError(e); }
                });

                DataConcern updated = dataService.getById(id);
                emitter.send(SseEmitter.event().data(
                        "\n\n---\n**RCA complete.** " +
                        "Sub-phase: " + updated.getSubPhase().label +
                        " | Status: " + updated.getStatus().name()));
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    // ── Impact Assessment Agent (AGT-004) — blocking ──────────────────────────

    @PostMapping("/concerns/{id}/impact")
    public ResponseEntity<Map<String, Object>> triggerImpact(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();

        String result = impactAgent.performAssessment(id);

        DataConcern updated = dataService.getById(id);
        return ResponseEntity.ok(Map.of(
                "concernId", id,
                "agentId", "AGT-004",
                "analysis", result,
                "phase", updated.getPhase().label,
                "subPhase", updated.getSubPhase().label,
                "status", updated.getStatus().name(),
                "impactAssessmentId", updated.getImpactAssessmentId() != null
                        ? updated.getImpactAssessmentId() : "pending"));
    }

    // ── Impact Assessment Agent (AGT-004) — streaming SSE ────────────────────

    @GetMapping(value = "/concerns/{id}/impact/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamImpact(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) {
            SseEmitter emitter = new SseEmitter();
            try { emitter.send(SseEmitter.event().data("error: concern not found")); }
            catch (IOException ignored) {}
            emitter.complete();
            return emitter;
        }

        SseEmitter emitter = new SseEmitter(180_000L);
        Thread.ofVirtual().start(() -> {
            try {
                emitter.send(SseEmitter.event()
                        .data("[AGT-004] Starting impact assessment for concern: " + id + "\n\n"));

                impactAgent.streamAssessment(id, chunk -> {
                    try { emitter.send(SseEmitter.event().data(chunk)); }
                    catch (IOException e) { emitter.completeWithError(e); }
                });

                DataConcern updated = dataService.getById(id);
                emitter.send(SseEmitter.event().data(
                        "\n\n---\n**Impact Assessment complete.** " +
                        "Sub-phase: " + updated.getSubPhase().label +
                        " | Status: " + updated.getStatus().name()));
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    // ── Full pipeline: Intake → Orchestrate → RCA → Orchestrate → Impact → Orchestrate ──

    /**
     * Full end-to-end pipeline: runs all 3 specialist agents (AGT-002, AGT-003, AGT-004)
     * each followed by the Orchestrator (AGT-001), moving the concern from Intake through
     * Impact Assessment in a single blocking call.
     */
    @PostMapping("/concerns/{id}/run-full-pipeline")
    public ResponseEntity<Map<String, Object>> runFullPipeline(@PathVariable String id) {
        DataConcern c = dataService.getById(id);
        if (c == null) return ResponseEntity.notFound().build();

        String intakeResult = intakeAgent.screenConcern(id);
        String orch1Result  = orchestratorAgent.processTransitionRequest(id);
        String rcaResult    = rcaAgent.performRca(id);
        String orch2Result  = orchestratorAgent.processTransitionRequest(id);
        String impactResult = impactAgent.performAssessment(id);
        String orch3Result  = orchestratorAgent.processTransitionRequest(id);

        DataConcern updated = dataService.getById(id);
        Map<String, Object> resp = new java.util.LinkedHashMap<>();
        resp.put("concernId", id);
        resp.put("intakeResult", intakeResult);
        resp.put("orchestrator1Result", orch1Result);
        resp.put("rcaResult", rcaResult);
        resp.put("orchestrator2Result", orch2Result);
        resp.put("impactResult", impactResult);
        resp.put("orchestrator3Result", orch3Result);
        resp.put("finalPhase", updated.getPhase().label);
        resp.put("finalSubPhase", updated.getSubPhase().label);
        resp.put("finalStatus", updated.getStatus().name());
        resp.put("phaseTransitions", updated.getPhaseHistory().size());
        return ResponseEntity.ok(resp);
    }

    // ── Agent status ──────────────────────────────────────────────────────────

    @GetMapping("/agents")
    public ResponseEntity<List<Map<String, Object>>> listAgents() {
        return ResponseEntity.ok(List.of(
                agentStatus("AGT-001", "Orchestrator Agent", "Cross-phase coordinator", "ACTIVE",
                        messageBus.getQueueDepth("AGT-001")),
                agentStatus("AGT-002", "Intake Screening Agent", "Intake → Screen / Screen Returned", "ACTIVE",
                        messageBus.getQueueDepth("AGT-002")),
                agentStatus("AGT-003", "RCA Agent", "RCA → RCA Under Review", "ACTIVE",
                        messageBus.getQueueDepth("AGT-003")),
                agentStatus("AGT-004", "Impact Assessment Agent", "Impact Assessment → IA Approved", "ACTIVE",
                        messageBus.getQueueDepth("AGT-004")),
                agentStatus("AGT-005", "Remediation Planner Agent", "Remediation", "CONFIGURED",
                        messageBus.getQueueDepth("AGT-005")),
                agentStatus("AGT-007", "Disposition Agent", "Disposition", "CONFIGURED",
                        messageBus.getQueueDepth("AGT-007")),
                agentStatus("AGT-008", "Closure Review Agent", "Closure Review", "CONFIGURED",
                        messageBus.getQueueDepth("AGT-008")),
                agentStatus("AGT-009", "Monitoring & Alerting Agent", "Cross-phase dashboard observer", "ACTIVE",
                        messageBus.getQueueDepth("AGT-009")),
                agentStatus("AGT-011", "Notification Agent", "Cross-phase communication", "ACTIVE",
                        messageBus.getQueueDepth("AGT-011"))
        ));
    }

    // ── Message bus log ───────────────────────────────────────────────────────

    @GetMapping("/agents/messages")
    public ResponseEntity<List<AgentMessage>> getMessages(
            @RequestParam(defaultValue = "100") int limit) {
        return ResponseEntity.ok(messageBus.getHistory(limit));
    }

    @GetMapping("/agents/messages/{concernId}")
    public ResponseEntity<List<AgentMessage>> getMessagesForConcern(@PathVariable String concernId) {
        return ResponseEntity.ok(messageBus.getHistoryForConcern(concernId));
    }

    // ── Helper ────────────────────────────────────────────────────────────────

    private Map<String, Object> agentStatus(String id, String name, String phase,
                                             String status, int queueDepth) {
        return Map.of("agentId", id, "name", name, "phaseOwnership", phase,
                "status", status, "queueDepth", queueDepth);
    }
}
