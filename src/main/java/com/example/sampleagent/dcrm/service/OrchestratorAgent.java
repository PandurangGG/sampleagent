package com.example.sampleagent.dcrm.service;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.*;
import com.example.sampleagent.dcrm.model.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * AGT-001 — DCRM Orchestrator Agent.
 *
 * Central router and state machine supervisor. Receives PHASE_TRANSITION_REQUEST
 * messages from specialist agents, evaluates their output quality, and decides
 * APPROVE | REQUEST_REVISION | ESCALATE | HOLD using a ReAct tool-use loop.
 */
@Service
public class OrchestratorAgent {

    private static final int MAX_ITERATIONS = 10;
    private static final String AGENT_ID = "AGT-001";

    private static final String SYSTEM_PROMPT = """
            You are the DCRM Orchestrator Agent (AGT-001). Your role is to manage the lifecycle of
            Data Concerns through seven phases:
            Intake → RCA → Impact Assessment → Remediation → Historical Impact Remediation → Disposition → Closure Review

            For each PHASE_TRANSITION_REQUEST you receive:
            1. Call get_concern() to retrieve full Data Concern details
            2. Call get_agent_output() to retrieve the requesting agent's work product
            3. Evaluate completeness, confidence, and quality of the output
            4. Apply decision logic:
               - If aging_days > 30 AND phase == INTAKE → ESCALATE as CRITICAL
               - If RCA confidence_score < 0.70 → REQUEST_REVISION from the RCA agent
               - If impact_score >= 8.0 → ESCALATE to human review before allowing Remediation transition
               - If all validations pass → APPROVE the transition
            5. Call approve_phase_transition(), request_revision(), or escalate_to_human() accordingly
            6. Always call record_orchestrator_decision() last to log your reasoning

            You must respond with structured JSON containing your decision and rationale.
            Be decisive. Data governance issues have real regulatory consequences.
            """;

    private final AnthropicClient client;
    private final DataConcernService dataService;
    private final AgentMessageBus messageBus;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OrchestratorAgent(
            @Value("${anthropic.api.key}") String apiKey,
            DataConcernService dataService,
            AgentMessageBus messageBus) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).build();
        this.dataService = dataService;
        this.messageBus = messageBus;
    }

    // ── Entry point ────────────────────────────────────────────────────────────

    public String processTransitionRequest(String concernId) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return "{\"error\": \"Concern not found: " + concernId + "\"}";

        String userContent = String.format(
                "Process PHASE_TRANSITION_REQUEST for Data Concern %s (currently in phase '%s', " +
                "sub-phase '%s', aging %d days, priority %s). Evaluate the agent output and decide " +
                "whether to approve the transition, request revision, or escalate to a human reviewer.",
                concernId, c.getPhase().label, c.getSubPhase().label,
                c.getAgingDays(), c.getPriority().name());

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content(userContent)
                .build());

        Message lastResponse = null;

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Message response = callClaude(messages);
            lastResponse = response;
            messages.add(buildAssistantParam(response));

            if (StopReason.END_TURN.equals(response.stopReason().orElse(null))) break;
            if (StopReason.TOOL_USE.equals(response.stopReason().orElse(null))) {
                List<ContentBlockParam> results = executeTools(response, concernId);
                messages.add(MessageParam.builder()
                        .role(MessageParam.Role.USER)
                        .contentOfBlockParams(results)
                        .build());
            } else {
                break;
            }
        }

        return lastResponse != null ? extractText(lastResponse) : "Orchestration complete.";
    }

    public void streamProcessing(String concernId, java.util.function.Consumer<String> onToken) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) { onToken.accept("[ERROR] Concern not found: " + concernId); return; }

        String userContent = String.format(
                "Process PHASE_TRANSITION_REQUEST for Data Concern %s (phase '%s', aging %d days, priority %s).",
                concernId, c.getPhase().label, c.getAgingDays(), c.getPriority().name());

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder().role(MessageParam.Role.USER).content(userContent).build());

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Message response = callClaude(messages);
            for (ContentBlock block : response.content()) {
                block.text().ifPresent(tb -> { if (!tb.text().isBlank()) onToken.accept(tb.text()); });
                block.toolUse().ifPresent(tu -> onToken.accept("\n\n**[Orchestrator calling: `" + tu.name() + "`]**\n\n"));
            }
            messages.add(buildAssistantParam(response));
            if (StopReason.END_TURN.equals(response.stopReason().orElse(null))) break;
            if (StopReason.TOOL_USE.equals(response.stopReason().orElse(null))) {
                List<ContentBlockParam> results = executeTools(response, concernId);
                messages.add(MessageParam.builder().role(MessageParam.Role.USER).contentOfBlockParams(results).build());
            } else break;
        }
    }

    // ── Claude API call ────────────────────────────────────────────────────────

    private Message callClaude(List<MessageParam> messages) {
        return client.messages().create(
                MessageCreateParams.builder()
                        .model(Model.of("claude-sonnet-4-6"))
                        .maxTokens(4096L)
                        .system(SYSTEM_PROMPT)
                        .addTool(getConcernTool())
                        .addTool(getAgentOutputTool())
                        .addTool(approveTransitionTool())
                        .addTool(requestRevisionTool())
                        .addTool(escalateToHumanTool())
                        .addTool(recordDecisionTool())
                        .messages(messages)
                        .build());
    }

    // ── Tool dispatcher ────────────────────────────────────────────────────────

    private List<ContentBlockParam> executeTools(Message response, String contextConcernId) {
        List<ContentBlockParam> results = new ArrayList<>();
        for (ContentBlock block : response.content()) {
            block.toolUse().ifPresent(tu -> {
                JsonValue input = tu._input();
                String cid = getField(input, "concern_id");
                if (cid.isBlank()) cid = contextConcernId;
                final String concernId = cid;

                String result = switch (tu.name()) {
                    case "get_concern" -> getConcern(concernId);
                    case "get_agent_output" -> getAgentOutput(concernId, getField(input, "output_type"));
                    case "approve_phase_transition" -> approveTransition(
                            concernId,
                            getField(input, "to_phase"),
                            getField(input, "to_sub_phase"),
                            getField(input, "rationale"));
                    case "request_revision" -> requestRevision(
                            concernId,
                            getField(input, "requesting_agent"),
                            getField(input, "revision_notes"));
                    case "escalate_to_human" -> escalateToHuman(
                            concernId,
                            getField(input, "reason"),
                            getField(input, "priority"));
                    case "record_orchestrator_decision" -> recordDecision(
                            concernId,
                            getField(input, "decision"),
                            getField(input, "rationale"));
                    default -> toJson(Map.of("error", "Unknown tool: " + tu.name()));
                };

                results.add(ContentBlockParam.ofToolResult(
                        ToolResultBlockParam.builder().toolUseId(tu.id()).content(result).build()));
            });
        }
        return results;
    }

    // ── Tool implementations ───────────────────────────────────────────────────

    private String getConcern(String concernId) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Concern not found: " + concernId));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", c.getId());
        r.put("title", c.getTitle());
        r.put("description", c.getDescription());
        r.put("phase", c.getPhase().label);
        r.put("subPhase", c.getSubPhase().label);
        r.put("status", c.getStatus().name());
        r.put("priority", c.getPriority().name());
        r.put("agingDays", c.getAgingDays());
        r.put("agingStatus", c.getAgingStatus().name());
        r.put("slaTargetDays", c.getSlaTargetDays());
        r.put("l0DataDomain", c.getL0DataDomain());
        r.put("l1DataDomain", c.getL1DataDomain());
        r.put("assignmentArea", c.getAssignmentArea());
        r.put("assignedTo", c.getAssignedTo());
        r.put("intakeScreeningId", c.getIntakeScreeningId());
        r.put("rcaId", c.getRcaId());
        r.put("impactAssessmentId", c.getImpactAssessmentId());
        r.put("createdAt", c.getCreatedAt() != null ? c.getCreatedAt().toString() : null);
        return toJson(r);
    }

    private String getAgentOutput(String concernId, String outputType) {
        return switch (outputType.toUpperCase()) {
            case "INTAKE" -> {
                IntakeScreeningResult sr = dataService.getScreeningResultForConcern(concernId);
                yield sr == null ? toJson(Map.of("status", "not_found", "message", "No intake screening result yet"))
                        : toJson(Map.of(
                                "screeningResult", sr.getScreeningResult(),
                                "assignedSubPhase", sr.getAssignedSubPhase().label,
                                "classifiedL0Domain", sr.getClassifiedL0Domain(),
                                "classifiedL1Domain", sr.getClassifiedL1Domain(),
                                "assignmentArea", sr.getAssignmentArea(),
                                "missingFields", sr.getMissingFields(),
                                "duplicateIds", sr.getDuplicateIds(),
                                "priority", sr.getPriority().name(),
                                "confidenceScore", sr.getConfidenceScore(),
                                "screeningNotes", sr.getScreeningNotes()));
            }
            case "RCA" -> {
                RcaReport rca = dataService.getRcaReportForConcern(concernId);
                yield rca == null ? toJson(Map.of("status", "not_found", "message", "No RCA report yet"))
                        : toJson(Map.of(
                                "rootCauseCategory", rca.getRootCauseCategory(),
                                "rootCauseSummary", rca.getRootCauseSummary(),
                                "confidenceScore", rca.getConfidenceScore(),
                                "recommendedImpactScope", rca.getRecommendedImpactScope(),
                                "estimatedComplexity", rca.getEstimatedRemediationComplexity(),
                                "systemicIssueDetected", rca.isSystemicIssueDetected()));
            }
            case "IMPACT" -> {
                ImpactAssessment ia = dataService.getImpactAssessmentForConcern(concernId);
                yield ia == null ? toJson(Map.of("status", "not_found", "message", "No impact assessment yet"))
                        : toJson(Map.of(
                                "overallImpactScore", ia.getOverallImpactScore(),
                                "impactCategory", ia.getImpactCategory(),
                                "regulatoryExposure", ia.getRegulatoryExposure(),
                                "historicalRemediationRequired", ia.isHistoricalRemediationRequired(),
                                "requiresExecutiveNotification", ia.isRequiresExecutiveNotification(),
                                "remediationUrgency", ia.getRemediationUrgency()));
            }
            default -> toJson(Map.of("error", "Unknown output_type: " + outputType + ". Use INTAKE, RCA, or IMPACT."));
        };
    }

    private String approveTransition(String concernId, String toPhase, String toSubPhase, String rationale) {
        Phase phase;
        SubPhase subPhase;
        DCStatus newStatus;
        try {
            phase = Phase.valueOf(toPhase.toUpperCase().replace(" ", "_").replace("-", "_"));
            subPhase = SubPhase.valueOf(toSubPhase.toUpperCase().replace(" ", "_").replace("-", "_").replace("(", "").replace(")", ""));
        } catch (IllegalArgumentException e) {
            return toJson(Map.of("error", "Invalid phase/sub-phase: " + toPhase + " / " + toSubPhase));
        }

        newStatus = switch (phase) {
            case RCA -> DCStatus.IN_RCA;
            case IMPACT_ASSESSMENT -> DCStatus.IN_IMPACT_ASSESSMENT;
            case REMEDIATION -> DCStatus.IN_REMEDIATION;
            case HISTORICAL_REMEDIATION -> DCStatus.IN_HISTORICAL_REMEDIATION;
            case DISPOSITION -> DCStatus.IN_DISPOSITION;
            case CLOSURE_REVIEW -> DCStatus.IN_CLOSURE_REVIEW;
            case CLOSED -> DCStatus.CLOSED;
            default -> DCStatus.IN_SCREENING;
        };

        dataService.applyTransition(concernId, phase, subPhase, newStatus, AGENT_ID, rationale);

        messageBus.publish(AGENT_ID, "AGT-NEXT", MessageType.PHASE_TRANSITION_APPROVED,
                concernId, Map.of("toPhase", toPhase, "rationale", rationale));

        return toJson(Map.of(
                "approved", true,
                "concernId", concernId,
                "transitionedTo", toPhase,
                "subPhase", toSubPhase,
                "rationale", rationale,
                "timestamp", Instant.now().toString()));
    }

    private String requestRevision(String concernId, String requestingAgent, String revisionNotes) {
        messageBus.publish(AGENT_ID, requestingAgent, MessageType.REVISION_REQUEST,
                concernId, Map.of("revisionNotes", revisionNotes, "requestedBy", AGENT_ID));

        DataConcern c = dataService.getById(concernId);
        if (c != null) {
            c.setStatus(DCStatus.ON_HOLD);
            dataService.update(c);
        }

        return toJson(Map.of(
                "revisionRequested", true,
                "concernId", concernId,
                "requestedFrom", requestingAgent,
                "revisionNotes", revisionNotes,
                "timestamp", Instant.now().toString()));
    }

    private String escalateToHuman(String concernId, String reason, String priority) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Concern not found: " + concernId));

        c.setStatus(DCStatus.ESCALATED);
        dataService.update(c);

        messageBus.publish(AGENT_ID, "AGT-011", MessageType.ESCALATION,
                concernId, Map.of("reason", reason, "priority", priority, "escalatedBy", AGENT_ID));

        return toJson(Map.of(
                "escalated", true,
                "concernId", concernId,
                "reason", reason,
                "priority", priority,
                "humanReviewRequired", true,
                "timestamp", Instant.now().toString()));
    }

    private String recordDecision(String concernId, String decision, String rationale) {
        messageBus.publish(AGENT_ID, AGENT_ID, MessageType.INFO,
                concernId, Map.of("decision", decision, "rationale", rationale, "agent", AGENT_ID));

        return toJson(Map.of(
                "logged", true,
                "concernId", concernId,
                "decision", decision,
                "rationale", rationale,
                "timestamp", Instant.now().toString()));
    }

    // ── Tool definitions ───────────────────────────────────────────────────────

    private Tool getConcernTool() {
        return Tool.builder().name("get_concern")
                .description("Retrieve full details of a Data Concern by ID, including current phase, priority, aging, and linked agent output IDs.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID, e.g. 144328")))
                                .build())
                        .required(List.of("concern_id")).build())
                .build();
    }

    private Tool getAgentOutputTool() {
        return Tool.builder().name("get_agent_output")
                .description("Retrieve the output produced by a specialist agent for a concern. output_type: INTAKE (screening result), RCA (root cause report), IMPACT (impact assessment).")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("output_type", JsonValue.from(Map.of("type", "string", "enum", List.of("INTAKE", "RCA", "IMPACT"), "description", "Which agent output to retrieve")))
                                .build())
                        .required(List.of("concern_id", "output_type")).build())
                .build();
    }

    private Tool approveTransitionTool() {
        return Tool.builder().name("approve_phase_transition")
                .description("Approve a phase transition for a Data Concern. Updates the concern phase, creates a transition record, and notifies the next agent.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("to_phase", JsonValue.from(Map.of("type", "string", "enum", List.of("INTAKE","RCA","IMPACT_ASSESSMENT","REMEDIATION","HISTORICAL_REMEDIATION","DISPOSITION","CLOSURE_REVIEW","CLOSED"), "description", "Target phase")))
                                .putAdditionalProperty("to_sub_phase", JsonValue.from(Map.of("type", "string", "description", "Target sub-phase name (e.g. RCA_IN_PROGRESS)")))
                                .putAdditionalProperty("rationale", JsonValue.from(Map.of("type", "string", "description", "Reason for approval")))
                                .build())
                        .required(List.of("concern_id", "to_phase", "to_sub_phase", "rationale")).build())
                .build();
    }

    private Tool requestRevisionTool() {
        return Tool.builder().name("request_revision")
                .description("Request the specialist agent to revise their output before a phase transition can be approved. Puts the concern ON_HOLD.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("requesting_agent", JsonValue.from(Map.of("type", "string", "description", "Agent ID to request revision from (e.g. AGT-002)")))
                                .putAdditionalProperty("revision_notes", JsonValue.from(Map.of("type", "string", "description", "Specific issues to address in the revision")))
                                .build())
                        .required(List.of("concern_id", "requesting_agent", "revision_notes")).build())
                .build();
    }

    private Tool escalateToHumanTool() {
        return Tool.builder().name("escalate_to_human")
                .description("Escalate the Data Concern to a human reviewer. Use when impact_score >= 8.0, aging is critical, or when AI confidence is insufficient for the decision.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("reason", JsonValue.from(Map.of("type", "string", "description", "Why human review is required")))
                                .putAdditionalProperty("priority", JsonValue.from(Map.of("type", "string", "enum", List.of("LOW","NORMAL","HIGH","CRITICAL"), "description", "Escalation priority")))
                                .build())
                        .required(List.of("concern_id", "reason", "priority")).build())
                .build();
    }

    private Tool recordDecisionTool() {
        return Tool.builder().name("record_orchestrator_decision")
                .description("Record the orchestrator's final decision in the audit log. Always call this as the last step.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("decision", JsonValue.from(Map.of("type", "string", "enum", List.of("APPROVE","REQUEST_REVISION","ESCALATE","HOLD"), "description", "The orchestrator decision")))
                                .putAdditionalProperty("rationale", JsonValue.from(Map.of("type", "string", "description", "Full reasoning behind the decision")))
                                .build())
                        .required(List.of("concern_id", "decision", "rationale")).build())
                .build();
    }

    // ── Utilities ──────────────────────────────────────────────────────────────

    private MessageParam buildAssistantParam(Message response) {
        List<ContentBlockParam> params = response.content().stream()
                .map(ContentBlock::toParam).collect(Collectors.toList());
        if (params.isEmpty()) {
            return MessageParam.builder().role(MessageParam.Role.ASSISTANT).content("").build();
        }
        return MessageParam.builder().role(MessageParam.Role.ASSISTANT).contentOfBlockParams(params).build();
    }

    private String extractText(Message response) {
        return response.content().stream()
                .flatMap(b -> b.text().stream())
                .map(tb -> tb.text())
                .filter(t -> !t.isBlank())
                .collect(Collectors.joining("\n\n"))
                .trim();
    }

    private String getField(JsonValue input, String key) {
        try {
            Map<String, Object> map = input.convert(new TypeReference<Map<String, Object>>() {});
            if (map == null) return "";
            Object val = map.get(key);
            return val != null ? val.toString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private String toJson(Object data) {
        try { return objectMapper.writeValueAsString(data); }
        catch (Exception e) { return "{\"error\": \"serialization failed\"}"; }
    }
}
