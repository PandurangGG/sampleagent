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
 * AGT-003 — DCRM Root Cause Analysis Agent.
 *
 * Performs structured RCA for Data Concerns that passed Intake screening.
 * Uses a ReAct loop to: retrieve concern + intake output, analyze root cause,
 * build a causal chain, detect systemic issues, and produce a formal RCA report.
 * On completion sends a PHASE_TRANSITION_REQUEST to AGT-001 (Orchestrator).
 */
@Service
public class RcaAgent {

    private static final int MAX_ITERATIONS = 12;
    private static final String AGENT_ID = "AGT-003";

    private static final String SYSTEM_PROMPT = """
            You are the DCRM Root Cause Analysis Agent (AGT-003). Your role is to perform a structured,
            evidence-based root cause analysis for Data Concerns that have passed intake screening.

            For each Data Concern assigned to you, follow this systematic workflow:
            1. Call get_concern_details() to read the full concern
            2. Call get_intake_screening_result() to retrieve what the Intake Agent found
            3. Call analyze_root_cause() — determine the primary root cause category:
               Process | System | Data | Human | External | Unknown
            4. Call identify_causal_chain() — build the sequence of contributing events/failures
            5. Call detect_systemic_issues() — check if the root cause could affect other concerns
            6. Call record_rca_report() with your complete findings

            Root cause categories:
            - Process: Missing controls, inadequate procedures, workflow gaps
            - System: Software bugs, integration failures, infrastructure issues
            - Data: Schema errors, data quality issues, mapping problems
            - Human: Manual errors, training gaps, access control violations
            - External: Vendor failures, regulatory changes, third-party data issues
            - Unknown: Insufficient evidence to determine root cause

            Confidence score guidelines (0.0–1.0):
            - ≥0.90: Clear, well-evidenced root cause
            - 0.75–0.89: Probable root cause with some uncertainty
            - 0.60–0.74: Plausible hypothesis, investigation recommended
            - <0.60: Insufficient evidence — flag for human review

            Impact scope recommendations:
            - NARROW: Single system, <1,000 records affected
            - MODERATE: 2-5 systems or 1,000–10,000 records
            - BROAD: 5+ systems or 10,000–100,000 records
            - ENTERPRISE: Cross-domain or >100,000 records / regulatory exposure

            Remediation complexity:
            - LOW: Config change or data patch, <1 week effort
            - MEDIUM: Code fix + data correction, 1-4 weeks
            - HIGH: Architectural change or large-scale remediation, 1-3 months
            - CRITICAL: Multi-team effort, regulatory involvement, >3 months

            Always produce a thorough, actionable RCA report. Data governance failures have real
            regulatory and financial consequences.
            """;

    private final AnthropicClient client;
    private final DataConcernService dataService;
    private final AgentMessageBus messageBus;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public RcaAgent(
            @Value("${anthropic.api.key}") String apiKey,
            DataConcernService dataService,
            AgentMessageBus messageBus) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).build();
        this.dataService = dataService;
        this.messageBus = messageBus;
    }

    // ── Entry points ────────────────────────────────────────────────────────────

    public String performRca(String concernId) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return "{\"error\": \"Concern not found: " + concernId + "\"}";

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Perform root cause analysis for Data Concern " + concernId +
                         " titled '" + c.getTitle() + "'. " +
                         "Retrieve the concern details and intake screening result, analyze the root cause, " +
                         "build the causal chain, detect any systemic issues, and record your RCA report.")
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

        return lastResponse != null ? extractText(lastResponse) : "RCA analysis complete.";
    }

    public void streamRca(String concernId, java.util.function.Consumer<String> onToken) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) { onToken.accept("[ERROR] Concern not found: " + concernId); return; }

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Perform RCA for Data Concern " + concernId + " '" + c.getTitle() + "'. " +
                         "Analyze root cause, build causal chain, detect systemic issues, record report.")
                .build());

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Message response = callClaude(messages);
            for (ContentBlock block : response.content()) {
                block.text().ifPresent(tb -> { if (!tb.text().isBlank()) onToken.accept(tb.text()); });
                block.toolUse().ifPresent(tu -> onToken.accept("\n\n**[RCA Agent calling: `" + tu.name() + "`]**\n\n"));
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
                        .addTool(getConcernDetailsTool())
                        .addTool(getIntakeScreeningResultTool())
                        .addTool(analyzeRootCauseTool())
                        .addTool(identifyCausalChainTool())
                        .addTool(detectSystemicIssuesTool())
                        .addTool(recordRcaReportTool())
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
                    case "get_concern_details" -> getConcernDetails(concernId);
                    case "get_intake_screening_result" -> getIntakeScreeningResult(concernId);
                    case "analyze_root_cause" -> analyzeRootCause(concernId,
                            getField(input, "title"), getField(input, "description"),
                            getField(input, "domain"), getField(input, "screening_notes"));
                    case "identify_causal_chain" -> identifyCausalChain(concernId,
                            getField(input, "root_cause_category"),
                            getField(input, "causal_entries_json"));
                    case "detect_systemic_issues" -> detectSystemicIssues(concernId,
                            getField(input, "root_cause_category"),
                            getField(input, "domain"));
                    case "record_rca_report" -> recordRcaReport(concernId,
                            getField(input, "root_cause_category"),
                            getField(input, "root_cause_summary"),
                            getField(input, "contributing_factors"),
                            getField(input, "evidence_referenced"),
                            getField(input, "recommended_impact_scope"),
                            getField(input, "estimated_complexity"),
                            getField(input, "rca_notes"),
                            getDoubleField(input, "confidence_score"),
                            getBooleanField(input, "systemic_issue_detected"),
                            getField(input, "affected_concerns_if_systemic"));
                    default -> toJson(Map.of("error", "Unknown tool: " + tu.name()));
                };

                results.add(ContentBlockParam.ofToolResult(
                        ToolResultBlockParam.builder().toolUseId(tu.id()).content(result).build()));
            });
        }
        return results;
    }

    // ── Tool implementations ───────────────────────────────────────────────────

    private String getConcernDetails(String concernId) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found: " + concernId));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", c.getId());
        r.put("title", c.getTitle());
        r.put("description", c.getDescription());
        r.put("phase", c.getPhase().label);
        r.put("subPhase", c.getSubPhase().label);
        r.put("priority", c.getPriority() != null ? c.getPriority().name() : "not set");
        r.put("agingDays", c.getAgingDays());
        r.put("l0DataDomain", c.getL0DataDomain());
        r.put("l1DataDomain", c.getL1DataDomain());
        r.put("assignmentArea", c.getAssignmentArea());
        r.put("intakeScreeningId", c.getIntakeScreeningId());
        r.put("rcaId", c.getRcaId());
        r.put("createdAt", c.getCreatedAt() != null ? c.getCreatedAt().toString() : null);
        return toJson(r);
    }

    private String getIntakeScreeningResult(String concernId) {
        IntakeScreeningResult sr = dataService.getScreeningResultForConcern(concernId);
        if (sr == null) return toJson(Map.of(
                "status", "not_found",
                "message", "No intake screening result found. The concern may not have been screened yet.",
                "concernId", concernId));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("screeningResult", sr.getScreeningResult());
        r.put("assignedSubPhase", sr.getAssignedSubPhase().label);
        r.put("classifiedL0Domain", sr.getClassifiedL0Domain());
        r.put("classifiedL1Domain", sr.getClassifiedL1Domain());
        r.put("assignmentArea", sr.getAssignmentArea());
        r.put("missingFields", sr.getMissingFields());
        r.put("duplicateIds", sr.getDuplicateIds());
        r.put("priority", sr.getPriority().name());
        r.put("screeningNotes", sr.getScreeningNotes());
        r.put("confidenceScore", sr.getConfidenceScore());
        r.put("completedAt", sr.getCompletedAt() != null ? sr.getCompletedAt().toString() : null);
        return toJson(r);
    }

    private String analyzeRootCause(String concernId, String title, String description,
                                     String domain, String screeningNotes) {
        DataConcern c = dataService.getById(concernId);
        String text = ((title != null ? title : "") + " " +
                       (description != null ? description : "") + " " +
                       (screeningNotes != null ? screeningNotes : "")).toLowerCase();

        String category;
        String[] factors;
        double confidence;
        String recommendedScope;
        String complexity;

        if (text.contains("migration") || text.contains("schema") || text.contains("etl") ||
            text.contains("connector") || text.contains("pipeline") || text.contains("api") ||
            text.contains("timeout") || text.contains("sync") || text.contains("integration")) {
            category = "System";
            factors = new String[]{
                "Integration or pipeline failure detected",
                "System-level data transformation issue",
                "Possible misconfiguration of data connector or ETL job"
            };
            confidence = 0.88;
            recommendedScope = text.contains("3,") || text.contains("5,") || text.contains("10,") ? "BROAD" : "MODERATE";
            complexity = text.contains("migration") ? "HIGH" : "MEDIUM";
        } else if (text.contains("policy") || text.contains("process") || text.contains("procedure") ||
                   text.contains("control") || text.contains("workflow") || text.contains("lifecycle")) {
            category = "Process";
            factors = new String[]{
                "Missing or inadequate operational control",
                "Process gap in data management lifecycle",
                "Insufficient monitoring or alerting"
            };
            confidence = 0.82;
            recommendedScope = "MODERATE";
            complexity = "MEDIUM";
        } else if (text.contains("access") || text.contains("permission") || text.contains("contractor") ||
                   text.contains("user") || text.contains("manual") || text.contains("training")) {
            category = "Human";
            factors = new String[]{
                "Access control violation or misconfiguration",
                "Human error or inadequate oversight",
                "Insufficient identity and access management controls"
            };
            confidence = 0.85;
            recommendedScope = "NARROW";
            complexity = "MEDIUM";
        } else if (text.contains("gdpr") || text.contains("pci") || text.contains("regulatory") ||
                   text.contains("compliance") || text.contains("sox") || text.contains("aml")) {
            category = "Process";
            factors = new String[]{
                "Regulatory compliance gap",
                "Data governance policy not enforced",
                "Missing or incorrect data retention/masking controls"
            };
            confidence = 0.90;
            recommendedScope = "BROAD";
            complexity = "HIGH";
        } else if (text.contains("stale") || text.contains("incorrect") || text.contains("duplicate") ||
                   text.contains("inconsistent") || text.contains("missing field") || text.contains("truncat")) {
            category = "Data";
            factors = new String[]{
                "Data quality issue at source or during transformation",
                "Incorrect data mapping or schema mismatch",
                "Missing validation logic in ingestion pipeline"
            };
            confidence = 0.80;
            recommendedScope = "MODERATE";
            complexity = "MEDIUM";
        } else {
            category = "System";
            factors = new String[]{
                "Technical failure in data processing chain",
                "Root cause requires further investigation"
            };
            confidence = 0.70;
            recommendedScope = "MODERATE";
            complexity = "MEDIUM";
        }

        // Adjust scope and complexity based on data volume clues
        if (text.matches(".*\\d{1,3},\\d{3},\\d{3}.*") || text.contains("million")) {
            recommendedScope = "ENTERPRISE";
            complexity = "CRITICAL";
            confidence = Math.min(confidence + 0.05, 0.95);
        } else if (text.matches(".*\\d{2,3},\\d{3}.*")) {
            if (!"ENTERPRISE".equals(recommendedScope)) recommendedScope = "BROAD";
        }

        return toJson(Map.of(
                "concernId", concernId,
                "rootCauseCategory", category,
                "suggestedContributingFactors", factors,
                "confidenceScore", confidence,
                "recommendedImpactScope", recommendedScope,
                "estimatedRemediationComplexity", complexity,
                "analysisNotes", "Initial category determined from concern content analysis. " +
                        "Confirm with causal chain and systemic issue detection before recording report."));
    }

    private String identifyCausalChain(String concernId, String rootCauseCategory,
                                        String causalEntriesJson) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found: " + concernId));

        List<Map<String, String>> chain = new ArrayList<>();

        String desc = c.getDescription() != null ? c.getDescription().toLowerCase() : "";
        String title = c.getTitle() != null ? c.getTitle().toLowerCase() : "";

        chain.add(Map.of(
                "step", "1",
                "event", "Initial trigger: " + (title.length() > 60 ? title.substring(0, 60) + "..." : title),
                "category", rootCauseCategory != null ? rootCauseCategory : "Unknown",
                "timestamp", "T-0 (origin event)"));

        if ("System".equalsIgnoreCase(rootCauseCategory)) {
            chain.add(Map.of("step", "2", "event", "System component failed or produced incorrect output",
                    "category", "System", "timestamp", "T+interval"));
            chain.add(Map.of("step", "3", "event", "Downstream consumers received/processed corrupted data",
                    "category", "Data", "timestamp", "T+propagation delay"));
            chain.add(Map.of("step", "4", "event", "Data quality anomaly detected during audit/monitoring",
                    "category", "Process", "timestamp", "T+detection lag"));
        } else if ("Process".equalsIgnoreCase(rootCauseCategory)) {
            chain.add(Map.of("step", "2", "event", "Process gap allowed data issue to go undetected",
                    "category", "Process", "timestamp", "T+interval"));
            chain.add(Map.of("step", "3", "event", "Affected data propagated to downstream systems",
                    "category", "Data", "timestamp", "T+propagation delay"));
            chain.add(Map.of("step", "4", "event", "Issue surfaced via audit, reconciliation, or user report",
                    "category", "Process", "timestamp", "T+detection lag"));
        } else if ("Human".equalsIgnoreCase(rootCauseCategory)) {
            chain.add(Map.of("step", "2", "event", "Human action or omission created data defect",
                    "category", "Human", "timestamp", "T+interval"));
            chain.add(Map.of("step", "3", "event", "Automated controls failed to catch the error",
                    "category", "Process", "timestamp", "T+propagation delay"));
            chain.add(Map.of("step", "4", "event", "Downstream impact observed and concern raised",
                    "category", "Data", "timestamp", "T+detection lag"));
        } else {
            chain.add(Map.of("step", "2", "event", "Data defect originated from root cause event",
                    "category", rootCauseCategory != null ? rootCauseCategory : "Unknown", "timestamp", "T+interval"));
            chain.add(Map.of("step", "3", "event", "Defect propagated through data pipeline",
                    "category", "Data", "timestamp", "T+propagation delay"));
            chain.add(Map.of("step", "4", "event", "Concern raised upon discovery",
                    "category", "Process", "timestamp", "T+detection lag"));
        }

        return toJson(Map.of(
                "concernId", concernId,
                "causalChainLength", chain.size(),
                "causalChain", chain,
                "analysis", "Causal chain constructed from concern description and root cause category. " +
                        "Review each step for accuracy before recording the RCA report."));
    }

    private String detectSystemicIssues(String concernId, String rootCauseCategory, String domain) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found: " + concernId));

        List<DataConcern> allActive = dataService.getAll().stream()
                .filter(x -> !x.getId().equals(concernId))
                .filter(x -> x.getPhase() != Phase.CLOSED)
                .collect(Collectors.toList());

        String titleLower = c.getTitle() != null ? c.getTitle().toLowerCase() : "";
        String descLower = c.getDescription() != null ? c.getDescription().toLowerCase() : "";

        List<String> relatedConcernIds = allActive.stream()
                .filter(x -> {
                    String xt = x.getTitle() != null ? x.getTitle().toLowerCase() : "";
                    String xd = x.getDescription() != null ? x.getDescription().toLowerCase() : "";
                    boolean sameDomain = domain != null && domain.equals(x.getL0DataDomain());
                    boolean sameArea = x.getAssignmentArea() != null &&
                            x.getAssignmentArea().equals(c.getAssignmentArea());
                    boolean keywordMatch = false;
                    String[] keywords = titleLower.split("\\s+");
                    for (String kw : keywords) {
                        if (kw.length() > 5 && (xt.contains(kw) || xd.contains(kw))) {
                            keywordMatch = true;
                            break;
                        }
                    }
                    return (sameDomain && sameArea) || keywordMatch;
                })
                .map(DataConcern::getId)
                .limit(5)
                .collect(Collectors.toList());

        boolean systemic = relatedConcernIds.size() >= 2 ||
                "ENTERPRISE".equals(rootCauseCategory) ||
                descLower.contains("all") || descLower.contains("across") ||
                descLower.contains("systemic") || descLower.contains("multiple system");

        String finding = systemic
                ? "Systemic issue indicators found: " + relatedConcernIds.size() +
                  " related active concerns in domain '" + domain + "'. " +
                  "Root cause may be shared — coordinated remediation recommended."
                : "No clear systemic indicators. Root cause appears isolated to this concern.";

        return toJson(Map.of(
                "concernId", concernId,
                "systemicIssueDetected", systemic,
                "relatedConcernIds", relatedConcernIds,
                "systemicRiskLevel", systemic ? (relatedConcernIds.size() >= 3 ? "HIGH" : "MEDIUM") : "LOW",
                "finding", finding,
                "recommendation", systemic
                        ? "Flag as systemic. Consider opening a parent concern or coordinating with " + domain + " domain owners."
                        : "Proceed with isolated remediation plan."));
    }

    private String recordRcaReport(String concernId, String rootCauseCategory,
                                    String rootCauseSummary, String contributingFactorsStr,
                                    String evidenceStr, String recommendedScope,
                                    String estimatedComplexity, String rcaNotes,
                                    double confidenceScore, boolean systemicIssueDetected,
                                    String affectedConcernsStr) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found: " + concernId));

        List<String> contributingFactors = parseCsvList(contributingFactorsStr);
        List<String> evidence = parseCsvList(evidenceStr);
        List<String> affectedConcerns = parseCsvList(affectedConcernsStr);

        if (contributingFactors.isEmpty()) {
            contributingFactors = List.of("Root cause identified via concern analysis",
                    "Downstream impact confirmed", "Standard data quality control gap");
        }

        RcaReport rca = new RcaReport();
        rca.setConcernId(concernId);
        rca.setRootCauseCategory(rootCauseCategory.isBlank() ? "System" : rootCauseCategory);
        rca.setRootCauseSummary(rootCauseSummary.isBlank()
                ? "Root cause: " + rca.getRootCauseCategory() + " failure — " + (c.getTitle() != null ? c.getTitle() : "")
                : rootCauseSummary);
        rca.setContributingFactors(contributingFactors);
        rca.setEvidenceReferenced(evidence.isEmpty() ? List.of("Concern description", "Intake screening result") : evidence);
        rca.setSystemicIssueDetected(systemicIssueDetected);
        rca.setAffectedConcernsIfSystemic(affectedConcerns);
        rca.setConfidenceScore(confidenceScore > 0 ? confidenceScore : 0.80);
        rca.setRecommendedImpactScope(recommendedScope.isBlank() ? "MODERATE" : recommendedScope.toUpperCase());
        rca.setEstimatedRemediationComplexity(estimatedComplexity.isBlank() ? "MEDIUM" : estimatedComplexity.toUpperCase());
        rca.setCompletedAt(Instant.now());

        dataService.saveRcaReport(rca);

        c.setSubPhase(SubPhase.RCA_REVIEW);
        c.setStatus(DCStatus.RCA_UNDER_REVIEW);
        dataService.update(c);

        messageBus.publish(AGENT_ID, "AGT-001", MessageType.PHASE_TRANSITION_REQUEST,
                concernId, Map.of(
                        "fromPhase", Phase.RCA.label,
                        "toPhase", Phase.IMPACT_ASSESSMENT.label,
                        "rcaReportId", rca.getId(),
                        "rootCauseCategory", rca.getRootCauseCategory(),
                        "confidenceScore", rca.getConfidenceScore(),
                        "systemicIssueDetected", systemicIssueDetected));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("recorded", true);
        result.put("rcaReportId", rca.getId());
        result.put("concernId", concernId);
        result.put("rootCauseCategory", rca.getRootCauseCategory());
        result.put("confidenceScore", rca.getConfidenceScore());
        result.put("recommendedImpactScope", rca.getRecommendedImpactScope());
        result.put("estimatedComplexity", rca.getEstimatedRemediationComplexity());
        result.put("systemicIssueDetected", systemicIssueDetected);
        result.put("subPhase", c.getSubPhase().label);
        result.put("nextAction", "PHASE_TRANSITION_REQUEST sent to AGT-001 for RCA → Impact Assessment");
        result.put("timestamp", Instant.now().toString());
        return toJson(result);
    }

    // ── Tool definitions ───────────────────────────────────────────────────────

    private Tool getConcernDetailsTool() {
        return Tool.builder().name("get_concern_details")
                .description("Retrieve full details of a Data Concern including title, description, domain, priority, aging, and linked report IDs.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .build())
                        .required(List.of("concern_id")).build())
                .build();
    }

    private Tool getIntakeScreeningResultTool() {
        return Tool.builder().name("get_intake_screening_result")
                .description("Retrieve the Intake Screening result for a concern — includes domain classification, screening notes, priority, and confidence score from AGT-002.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .build())
                        .required(List.of("concern_id")).build())
                .build();
    }

    private Tool analyzeRootCauseTool() {
        return Tool.builder().name("analyze_root_cause")
                .description("Analyze the root cause of a Data Concern and suggest a root cause category, contributing factors, impact scope, and remediation complexity. Returns analysis to guide your RCA report.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("title", JsonValue.from(Map.of("type", "string", "description", "Concern title")))
                                .putAdditionalProperty("description", JsonValue.from(Map.of("type", "string", "description", "Concern description")))
                                .putAdditionalProperty("domain", JsonValue.from(Map.of("type", "string", "description", "L0 data domain")))
                                .putAdditionalProperty("screening_notes", JsonValue.from(Map.of("type", "string", "description", "Notes from the Intake Screening Agent")))
                                .build())
                        .required(List.of("concern_id", "title", "description")).build())
                .build();
    }

    private Tool identifyCausalChainTool() {
        return Tool.builder().name("identify_causal_chain")
                .description("Build the causal chain — the sequence of events that led to the data concern. Returns an ordered list of contributing events from origin to discovery.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("root_cause_category", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("Process", "System", "Data", "Human", "External", "Unknown"),
                                        "description", "Primary root cause category")))
                                .putAdditionalProperty("causal_entries_json", JsonValue.from(Map.of("type", "string",
                                        "description", "Optional JSON array of causal entries you want to record, or leave empty for auto-generation")))
                                .build())
                        .required(List.of("concern_id", "root_cause_category")).build())
                .build();
    }

    private Tool detectSystemicIssuesTool() {
        return Tool.builder().name("detect_systemic_issues")
                .description("Check if the root cause may be systemic — affecting multiple Data Concerns across the organization. Compares against active concerns in the same domain and area.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("root_cause_category", JsonValue.from(Map.of("type", "string", "description", "Identified root cause category")))
                                .putAdditionalProperty("domain", JsonValue.from(Map.of("type", "string", "description", "L0 data domain of the concern")))
                                .build())
                        .required(List.of("concern_id", "root_cause_category", "domain")).build())
                .build();
    }

    private Tool recordRcaReportTool() {
        return Tool.builder().name("record_rca_report")
                .description("Record the completed RCA report for the Data Concern. This transitions the concern to RCA Under Review and sends a PHASE_TRANSITION_REQUEST to the Orchestrator (AGT-001).")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string")))
                                .putAdditionalProperty("root_cause_category", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("Process", "System", "Data", "Human", "External", "Unknown"))))
                                .putAdditionalProperty("root_cause_summary", JsonValue.from(Map.of("type", "string",
                                        "description", "2-4 sentence summary of the root cause finding")))
                                .putAdditionalProperty("contributing_factors", JsonValue.from(Map.of("type", "string",
                                        "description", "Comma-separated list of contributing factors")))
                                .putAdditionalProperty("evidence_referenced", JsonValue.from(Map.of("type", "string",
                                        "description", "Comma-separated list of evidence sources (logs, reports, etc.)")))
                                .putAdditionalProperty("recommended_impact_scope", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("NARROW", "MODERATE", "BROAD", "ENTERPRISE"))))
                                .putAdditionalProperty("estimated_complexity", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("LOW", "MEDIUM", "HIGH", "CRITICAL"))))
                                .putAdditionalProperty("rca_notes", JsonValue.from(Map.of("type", "string",
                                        "description", "Additional analyst notes")))
                                .putAdditionalProperty("confidence_score", JsonValue.from(Map.of("type", "number",
                                        "description", "Confidence in root cause finding (0.0-1.0)")))
                                .putAdditionalProperty("systemic_issue_detected", JsonValue.from(Map.of("type", "boolean",
                                        "description", "True if this root cause likely affects other concerns")))
                                .putAdditionalProperty("affected_concerns_if_systemic", JsonValue.from(Map.of("type", "string",
                                        "description", "Comma-separated IDs of other concerns sharing this root cause")))
                                .build())
                        .required(List.of("concern_id", "root_cause_category", "root_cause_summary",
                                "recommended_impact_scope", "estimated_complexity",
                                "confidence_score", "systemic_issue_detected")).build())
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

    private double getDoubleField(JsonValue input, String key) {
        try {
            Map<String, Object> map = input.convert(new TypeReference<Map<String, Object>>() {});
            if (map == null) return 0.0;
            Object val = map.get(key);
            if (val instanceof Number) return ((Number) val).doubleValue();
            return val != null ? Double.parseDouble(val.toString()) : 0.0;
        } catch (Exception e) {
            return 0.0;
        }
    }

    private boolean getBooleanField(JsonValue input, String key) {
        try {
            Map<String, Object> map = input.convert(new TypeReference<Map<String, Object>>() {});
            if (map == null) return false;
            Object val = map.get(key);
            if (val instanceof Boolean) return (Boolean) val;
            return val != null && ("true".equalsIgnoreCase(val.toString()) || "1".equals(val.toString()));
        } catch (Exception e) {
            return false;
        }
    }

    private List<String> parseCsvList(String input) {
        if (input == null || input.isBlank() || input.equals("[]") || input.equals("none")) {
            return new ArrayList<>();
        }
        return Arrays.stream(input.split("[,\\[\\]]"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }

    private String toJson(Object data) {
        try { return objectMapper.writeValueAsString(data); }
        catch (Exception e) { return "{\"error\": \"serialization failed\"}"; }
    }
}
