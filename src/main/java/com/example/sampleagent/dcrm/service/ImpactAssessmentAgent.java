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
 * AGT-004 — DCRM Impact Assessment Agent.
 *
 * Quantifies the business, regulatory, and financial impact of a Data Concern
 * that has completed Root Cause Analysis. Uses a ReAct loop to: retrieve concern
 * and RCA report, assess affected record/system scope, evaluate regulatory exposure,
 * estimate financial exposure, and produce a formal Impact Assessment.
 * On completion sends a PHASE_TRANSITION_REQUEST to AGT-001 (Orchestrator).
 */
@Service
public class ImpactAssessmentAgent {

    private static final int MAX_ITERATIONS = 12;
    private static final String AGENT_ID = "AGT-004";

    private static final String SYSTEM_PROMPT = """
            You are the DCRM Impact Assessment Agent (AGT-004). Your role is to quantify the full
            business, regulatory, and financial impact of a Data Concern that has completed RCA.

            For each Data Concern assigned to you, follow this systematic workflow:
            1. Call get_concern_details() to read the full concern
            2. Call get_rca_report() to retrieve the root cause findings from AGT-003
            3. Call assess_record_scope() — determine the number of records, tables, and systems affected
            4. Call evaluate_regulatory_exposure() — assess regulatory risk (GDPR, PCI-DSS, AML, SOX, etc.)
            5. Call estimate_financial_exposure() — calculate estimated financial cost and urgency
            6. Call record_impact_assessment() with your complete findings

            Impact scoring (0.0–10.0):
            - 0.0–2.9: LOW — Minimal business impact, standard remediation timeline
            - 3.0–5.9: MEDIUM — Moderate impact, expedited handling recommended
            - 6.0–7.9: HIGH — Significant impact, escalation consideration
            - 8.0–10.0: CRITICAL — Severe impact, ESCALATE to human review before Remediation

            Regulatory exposure levels:
            - NONE: No regulatory implications
            - LOW: Minor reporting obligation, informational only
            - MEDIUM: May require regulatory notification or audit response
            - HIGH: Mandatory regulatory reporting (e.g. GDPR breach notification, PCI incident)
            - CRITICAL: Immediate regulatory action required; possible penalty exposure

            Remediation urgency:
            - STANDARD: Remediate within normal SLA
            - EXPEDITED: Remediate within 2x normal pace
            - EMERGENCY: All-hands, immediate action required

            IMPORTANT: If overallImpactScore >= 8.0, the Orchestrator WILL escalate to human review
            before allowing Remediation to start. Flag this clearly in your assessment.

            Be thorough and conservative in your estimates — understating impact delays remediation
            and increases regulatory risk.
            """;

    private final AnthropicClient client;
    private final DataConcernService dataService;
    private final AgentMessageBus messageBus;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ImpactAssessmentAgent(
            @Value("${anthropic.api.key}") String apiKey,
            DataConcernService dataService,
            AgentMessageBus messageBus) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).build();
        this.dataService = dataService;
        this.messageBus = messageBus;
    }

    // ── Entry points ────────────────────────────────────────────────────────────

    public String performAssessment(String concernId) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return "{\"error\": \"Concern not found: " + concernId + "\"}";

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Perform impact assessment for Data Concern " + concernId +
                         " titled '" + c.getTitle() + "'. " +
                         "Retrieve the concern and RCA report, assess affected scope, evaluate regulatory " +
                         "exposure, estimate financial impact, and record your Impact Assessment.")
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

        return lastResponse != null ? extractText(lastResponse) : "Impact assessment complete.";
    }

    public void streamAssessment(String concernId, java.util.function.Consumer<String> onToken) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) { onToken.accept("[ERROR] Concern not found: " + concernId); return; }

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Perform impact assessment for Data Concern " + concernId + " '" + c.getTitle() + "'. " +
                         "Assess scope, regulatory exposure, financial exposure, record assessment.")
                .build());

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Message response = callClaude(messages);
            for (ContentBlock block : response.content()) {
                block.text().ifPresent(tb -> { if (!tb.text().isBlank()) onToken.accept(tb.text()); });
                block.toolUse().ifPresent(tu -> onToken.accept("\n\n**[Impact Agent calling: `" + tu.name() + "`]**\n\n"));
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
                        .addTool(getRcaReportTool())
                        .addTool(assessRecordScopeTool())
                        .addTool(evaluateRegulatoryExposureTool())
                        .addTool(estimateFinancialExposureTool())
                        .addTool(recordImpactAssessmentTool())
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
                    case "get_rca_report" -> getRcaReport(concernId);
                    case "assess_record_scope" -> assessRecordScope(concernId,
                            getField(input, "description"), getField(input, "rca_scope"));
                    case "evaluate_regulatory_exposure" -> evaluateRegulatoryExposure(concernId,
                            getField(input, "domain"), getField(input, "description"),
                            getField(input, "rca_category"));
                    case "estimate_financial_exposure" -> estimateFinancialExposure(concernId,
                            getLongField(input, "record_count"),
                            getField(input, "regulatory_exposure"),
                            getField(input, "rca_complexity"),
                            getField(input, "priority"));
                    case "record_impact_assessment" -> recordImpactAssessment(concernId,
                            getLongField(input, "record_count"),
                            getIntField(input, "table_count"),
                            getIntField(input, "system_count"),
                            getDoubleField(input, "business_impact_score"),
                            getField(input, "downstream_systems"),
                            getField(input, "regulatory_exposure"),
                            getField(input, "financial_exposure_estimate"),
                            getBooleanField(input, "historical_remediation_required"),
                            getDoubleField(input, "overall_impact_score"),
                            getField(input, "impact_category"),
                            getField(input, "remediation_urgency"),
                            getBooleanField(input, "requires_executive_notification"),
                            getField(input, "assessment_notes"));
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
        r.put("rcaId", c.getRcaId());
        r.put("impactAssessmentId", c.getImpactAssessmentId());
        return toJson(r);
    }

    private String getRcaReport(String concernId) {
        RcaReport rca = dataService.getRcaReportForConcern(concernId);
        if (rca == null) return toJson(Map.of(
                "status", "not_found",
                "message", "No RCA report found. The concern may not have completed RCA yet.",
                "concernId", concernId));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rootCauseCategory", rca.getRootCauseCategory());
        r.put("rootCauseSummary", rca.getRootCauseSummary());
        r.put("contributingFactors", rca.getContributingFactors());
        r.put("systemicIssueDetected", rca.isSystemicIssueDetected());
        r.put("affectedConcernsIfSystemic", rca.getAffectedConcernsIfSystemic());
        r.put("confidenceScore", rca.getConfidenceScore());
        r.put("recommendedImpactScope", rca.getRecommendedImpactScope());
        r.put("estimatedRemediationComplexity", rca.getEstimatedRemediationComplexity());
        r.put("completedAt", rca.getCompletedAt() != null ? rca.getCompletedAt().toString() : null);
        return toJson(r);
    }

    private String assessRecordScope(String concernId, String description, String rcaScope) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found: " + concernId));

        String text = ((description != null ? description : "") + " " +
                       (c.getDescription() != null ? c.getDescription() : "")).toLowerCase();

        // Extract record counts from description via pattern matching
        long recordCount = 0;
        int tableCount = 1;
        int systemCount = 1;

        java.util.regex.Pattern numPattern = java.util.regex.Pattern.compile("(\\d[\\d,]*)\\s*(records?|rows?|entries|customers?|accounts?|transactions?)");
        java.util.regex.Matcher m = numPattern.matcher(text);
        while (m.find()) {
            try {
                long n = Long.parseLong(m.group(1).replace(",", ""));
                if (n > recordCount) recordCount = n;
            } catch (NumberFormatException ignored) {}
        }
        if (recordCount == 0) {
            if (text.contains("million")) recordCount = 3_200_000L;
            else if (text.contains("thousand")) recordCount = 5_000L;
            else recordCount = 500L;
        }

        if ("BROAD".equalsIgnoreCase(rcaScope) || "ENTERPRISE".equalsIgnoreCase(rcaScope)) {
            tableCount = 5; systemCount = 4;
        } else if ("MODERATE".equalsIgnoreCase(rcaScope)) {
            tableCount = 3; systemCount = 2;
        }

        String[] systemKeywords = {"pipeline", "api", "dashboard", "reporting", "ledger", "credit", "crm",
                "analytics", "core banking", "payments", "compliance"};
        for (String kw : systemKeywords) {
            if (text.contains(kw)) systemCount = Math.min(systemCount + 1, 10);
        }

        return toJson(Map.of(
                "concernId", concernId,
                "estimatedRecordCount", recordCount,
                "estimatedTableCount", tableCount,
                "estimatedSystemCount", systemCount,
                "historicalRemediationLikely", recordCount > 10_000 || "ENTERPRISE".equalsIgnoreCase(rcaScope),
                "downstreamSystemsHint", buildDownstreamHint(c.getL1DataDomain(), systemCount),
                "note", "Record counts extracted from concern description. Validate with data engineering team."));
    }

    private String evaluateRegulatoryExposure(String concernId, String domain,
                                               String description, String rcaCategory) {
        String text = ((description != null ? description : "") + " " + (domain != null ? domain : "")).toLowerCase();
        DataConcern c = dataService.getById(concernId);
        if (c != null && c.getDescription() != null) text += " " + c.getDescription().toLowerCase();

        String exposure;
        String framework = "None";
        String action;

        if (text.contains("gdpr") || text.contains("data residency") || text.contains("retention") ||
            text.contains("personal data") || text.contains("pii") || text.contains("ssn") ||
            text.contains("social security")) {
            exposure = "HIGH";
            framework = "GDPR";
            action = "Mandatory DPA notification within 72h if breach confirmed. DPO review required.";
        } else if (text.contains("pci") || text.contains("pan") || text.contains("cardholder") ||
                   text.contains("payment card") || text.contains("credit card")) {
            exposure = "CRITICAL";
            framework = "PCI-DSS";
            action = "Immediate PCI incident response. QSA notification likely required. Card network notification.";
        } else if (text.contains("aml") || text.contains("kyc") || text.contains("bsa") ||
                   text.contains("suspicious") || text.contains("financial crime")) {
            exposure = "HIGH";
            framework = "AML/BSA";
            action = "FinCEN and primary regulator notification if data integrity compromised. SAR filing review.";
        } else if (text.contains("pillar 3") || text.contains("capital ratio") || text.contains("sox") ||
                   text.contains("financial statement") || text.contains("regulatory report")) {
            exposure = "HIGH";
            framework = "SOX/Basel";
            action = "Regulatory disclosure may be required. CFO/CRO notification. External auditor loop-in.";
        } else if ("Risk".equalsIgnoreCase(domain) || text.contains("compliance") ||
                   text.contains("regulatory")) {
            exposure = "MEDIUM";
            framework = "General Regulatory";
            action = "Internal compliance review. Assess if breach notification thresholds are met.";
        } else if ("Finance".equalsIgnoreCase(domain)) {
            exposure = "MEDIUM";
            framework = "Financial Services";
            action = "Review against applicable financial regulations. Internal audit notification.";
        } else {
            exposure = "LOW";
            framework = "Internal Policy";
            action = "Follow internal data governance procedures. No immediate regulatory notification required.";
        }

        return toJson(Map.of(
                "concernId", concernId,
                "regulatoryExposure", exposure,
                "applicableFramework", framework,
                "requiredAction", action,
                "breachNotificationRequired", "CRITICAL".equals(exposure) || "HIGH".equals(exposure),
                "recommendation", "Validate with Legal/Compliance before closing the Impact Assessment."));
    }

    private String estimateFinancialExposure(String concernId, long recordCount,
                                              String regulatoryExposure, String rcaComplexity,
                                              String priority) {
        double basePerRecord = 0;
        String currency = "USD";

        if ("CRITICAL".equals(regulatoryExposure)) {
            basePerRecord = 250.0;
        } else if ("HIGH".equals(regulatoryExposure)) {
            basePerRecord = 100.0;
        } else if ("MEDIUM".equals(regulatoryExposure)) {
            basePerRecord = 25.0;
        } else {
            basePerRecord = 5.0;
        }

        double remediationCost = switch (rcaComplexity == null ? "MEDIUM" : rcaComplexity.toUpperCase()) {
            case "CRITICAL" -> 500_000;
            case "HIGH" -> 200_000;
            case "MEDIUM" -> 75_000;
            default -> 25_000;
        };

        long effectiveRecords = Math.max(recordCount, 100L);
        double dataRisk = Math.min(effectiveRecords * basePerRecord, 50_000_000.0);
        double totalEstimate = dataRisk + remediationCost;

        String urgency = "STANDARD";
        if ("P1".equalsIgnoreCase(priority) || "CRITICAL".equals(regulatoryExposure)) {
            urgency = "EMERGENCY";
        } else if ("P2".equalsIgnoreCase(priority) || "HIGH".equals(regulatoryExposure)) {
            urgency = "EXPEDITED";
        }

        String rangeLabel = totalEstimate < 100_000 ? "$10K–$100K"
                : totalEstimate < 1_000_000 ? "$100K–$1M"
                : totalEstimate < 10_000_000 ? "$1M–$10M"
                : ">$10M";

        boolean requiresExec = totalEstimate >= 1_000_000 ||
                "CRITICAL".equals(regulatoryExposure) ||
                "P1".equalsIgnoreCase(priority);

        return toJson(Map.of(
                "concernId", concernId,
                "estimatedFinancialExposure", rangeLabel,
                "remediationCostEstimate", Math.round(remediationCost),
                "dataRiskEstimate", Math.round(dataRisk),
                "totalExposureEstimate", Math.round(totalEstimate),
                "remediationUrgency", urgency,
                "requiresExecutiveNotification", requiresExec,
                "currency", currency,
                "disclaimer", "Estimates based on industry benchmarks. Actual costs subject to legal and operational assessment."));
    }

    private String recordImpactAssessment(String concernId, long recordCount, int tableCount,
                                           int systemCount, double businessImpactScore,
                                           String downstreamSystemsStr, String regulatoryExposure,
                                           String financialExposureEstimate,
                                           boolean historicalRemediationRequired,
                                           double overallImpactScore, String impactCategory,
                                           String remediationUrgency,
                                           boolean requiresExecutiveNotification,
                                           String assessmentNotes) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found: " + concernId));

        List<String> downstreamSystems = parseCsvList(downstreamSystemsStr);
        if (downstreamSystems.isEmpty()) {
            downstreamSystems = buildDownstreamHint(c.getL1DataDomain(), Math.max(systemCount, 1));
        }

        // Auto-compute overall score if not provided or out of range
        if (overallImpactScore <= 0 || overallImpactScore > 10) {
            double regFactor = switch (regulatoryExposure == null ? "LOW" : regulatoryExposure.toUpperCase()) {
                case "CRITICAL" -> 4.0;
                case "HIGH" -> 3.0;
                case "MEDIUM" -> 2.0;
                default -> 1.0;
            };
            double recordFactor = recordCount > 100_000 ? 3.0 : recordCount > 10_000 ? 2.0 : 1.0;
            double biz = businessImpactScore > 0 ? Math.min(businessImpactScore, 10.0) : 5.0;
            overallImpactScore = Math.min(10.0, (biz * 0.4) + (regFactor * 1.5) + (recordFactor * 1.0));
        }

        if (impactCategory == null || impactCategory.isBlank()) {
            impactCategory = overallImpactScore >= 8.0 ? "CRITICAL"
                    : overallImpactScore >= 6.0 ? "HIGH"
                    : overallImpactScore >= 3.0 ? "MEDIUM" : "LOW";
        }
        if (remediationUrgency == null || remediationUrgency.isBlank()) {
            remediationUrgency = overallImpactScore >= 8.0 ? "EMERGENCY"
                    : overallImpactScore >= 6.0 ? "EXPEDITED" : "STANDARD";
        }

        ImpactAssessment ia = new ImpactAssessment();
        ia.setConcernId(concernId);
        ia.setRecordCount(Math.max(recordCount, 0));
        ia.setTableCount(Math.max(tableCount, 1));
        ia.setSystemCount(Math.max(systemCount, 1));
        ia.setBusinessImpactScore(businessImpactScore > 0 ? businessImpactScore : overallImpactScore * 0.8);
        ia.setDownstreamSystemsAffected(downstreamSystems);
        ia.setRegulatoryExposure(regulatoryExposure == null || regulatoryExposure.isBlank() ? "LOW" : regulatoryExposure.toUpperCase());
        ia.setFinancialExposureEstimate(financialExposureEstimate.isBlank() ? "TBD" : financialExposureEstimate);
        ia.setHistoricalRemediationRequired(historicalRemediationRequired);
        ia.setOverallImpactScore(Math.round(overallImpactScore * 100.0) / 100.0);
        ia.setImpactCategory(impactCategory.toUpperCase());
        ia.setRemediationUrgency(remediationUrgency.toUpperCase());
        ia.setRequiresExecutiveNotification(requiresExecutiveNotification ||
                overallImpactScore >= 8.0 || "CRITICAL".equals(ia.getRegulatoryExposure()));
        ia.setCompletedAt(Instant.now());

        dataService.saveImpactAssessment(ia);

        c.setSubPhase(SubPhase.IA_APPROVED);
        c.setStatus(DCStatus.IN_IMPACT_ASSESSMENT);
        dataService.update(c);

        messageBus.publish(AGENT_ID, "AGT-001", MessageType.PHASE_TRANSITION_REQUEST,
                concernId, Map.of(
                        "fromPhase", Phase.IMPACT_ASSESSMENT.label,
                        "toPhase", Phase.REMEDIATION.label,
                        "impactAssessmentId", ia.getId(),
                        "overallImpactScore", ia.getOverallImpactScore(),
                        "impactCategory", ia.getImpactCategory(),
                        "regulatoryExposure", ia.getRegulatoryExposure(),
                        "requiresEscalation", ia.isRequiresExecutiveNotification()));

        if (ia.isRequiresExecutiveNotification()) {
            messageBus.publish(AGENT_ID, "AGT-011", MessageType.ESCALATION,
                    concernId, Map.of(
                            "reason", "Impact score " + ia.getOverallImpactScore() + " ≥ 8.0 — executive notification required",
                            "impactCategory", ia.getImpactCategory(),
                            "regulatoryExposure", ia.getRegulatoryExposure()));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("recorded", true);
        result.put("impactAssessmentId", ia.getId());
        result.put("concernId", concernId);
        result.put("overallImpactScore", ia.getOverallImpactScore());
        result.put("impactCategory", ia.getImpactCategory());
        result.put("regulatoryExposure", ia.getRegulatoryExposure());
        result.put("remediationUrgency", ia.getRemediationUrgency());
        result.put("requiresExecutiveNotification", ia.isRequiresExecutiveNotification());
        result.put("historicalRemediationRequired", ia.isHistoricalRemediationRequired());
        result.put("subPhase", c.getSubPhase().label);
        result.put("nextAction", ia.isRequiresExecutiveNotification()
                ? "ESCALATION sent to AGT-011. AGT-001 will ESCALATE to human review before approving Remediation."
                : "PHASE_TRANSITION_REQUEST sent to AGT-001 for Impact Assessment → Remediation");
        result.put("timestamp", Instant.now().toString());
        return toJson(result);
    }

    // ── Helper ─────────────────────────────────────────────────────────────────

    private List<String> buildDownstreamHint(String l1Domain, int count) {
        List<String> systems = new ArrayList<>();
        if (l1Domain == null) {
            systems.add("Data Platform"); systems.add("Analytics Dashboard");
            return systems.subList(0, Math.min(count, systems.size()));
        }
        switch (l1Domain) {
            case "Core Banking" -> {
                systems.addAll(List.of("Credit Scoring Engine", "Regulatory Reporting System",
                        "Customer 360 Platform", "Audit Trail System", "GL / Finance Reporting"));
            }
            case "Payments" -> {
                systems.addAll(List.of("Payment Ledger", "Reconciliation System",
                        "SWIFT/SEPA Gateway", "Fraud Detection System", "Treasury System"));
            }
            case "Customer Data" -> {
                systems.addAll(List.of("CRM Platform", "Marketing Automation",
                        "KYC Verification System", "Customer Portal", "Analytics Dashboard"));
            }
            case "Data Platform" -> {
                systems.addAll(List.of("Analytics Pipeline", "Data Warehouse",
                        "Downstream Reporting", "ML Feature Store", "Monitoring Dashboard"));
            }
            case "Compliance" -> {
                systems.addAll(List.of("Regulatory Reporting", "Audit Management System",
                        "AML Screening", "Document Management", "Risk Dashboard"));
            }
            case "Analytics" -> {
                systems.addAll(List.of("Business Intelligence Platform", "KPI Dashboard",
                        "Pricing Engine", "Campaign Management", "Executive Reporting"));
            }
            default -> {
                systems.addAll(List.of("Core Data Platform", "Analytics Dashboard",
                        "Reporting System", "Audit Trail", "Downstream Applications"));
            }
        }
        return systems.subList(0, Math.min(count, systems.size()));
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

    private Tool getRcaReportTool() {
        return Tool.builder().name("get_rca_report")
                .description("Retrieve the RCA report produced by AGT-003 — includes root cause category, summary, contributing factors, impact scope recommendation, and complexity estimate.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .build())
                        .required(List.of("concern_id")).build())
                .build();
    }

    private Tool assessRecordScopeTool() {
        return Tool.builder().name("assess_record_scope")
                .description("Estimate the number of records, tables, and systems affected by the data concern, and whether historical remediation will be required.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("description", JsonValue.from(Map.of("type", "string", "description", "Concern description for extraction")))
                                .putAdditionalProperty("rca_scope", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("NARROW", "MODERATE", "BROAD", "ENTERPRISE"),
                                        "description", "Recommended impact scope from RCA report")))
                                .build())
                        .required(List.of("concern_id", "description", "rca_scope")).build())
                .build();
    }

    private Tool evaluateRegulatoryExposureTool() {
        return Tool.builder().name("evaluate_regulatory_exposure")
                .description("Assess the regulatory exposure level and applicable framework (GDPR, PCI-DSS, AML, SOX). Returns required regulatory actions and breach notification guidance.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("domain", JsonValue.from(Map.of("type", "string", "description", "L0 data domain")))
                                .putAdditionalProperty("description", JsonValue.from(Map.of("type", "string", "description", "Concern description")))
                                .putAdditionalProperty("rca_category", JsonValue.from(Map.of("type", "string", "description", "Root cause category from RCA")))
                                .build())
                        .required(List.of("concern_id", "domain", "description")).build())
                .build();
    }

    private Tool estimateFinancialExposureTool() {
        return Tool.builder().name("estimate_financial_exposure")
                .description("Estimate the total financial exposure including remediation cost and data-risk cost. Returns financial range, remediation urgency, and executive notification flag.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("record_count", JsonValue.from(Map.of("type", "integer", "description", "Number of affected records")))
                                .putAdditionalProperty("regulatory_exposure", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("NONE", "LOW", "MEDIUM", "HIGH", "CRITICAL"))))
                                .putAdditionalProperty("rca_complexity", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("LOW", "MEDIUM", "HIGH", "CRITICAL"))))
                                .putAdditionalProperty("priority", JsonValue.from(Map.of("type", "string", "description", "Concern priority (P1-P4)")))
                                .build())
                        .required(List.of("concern_id", "record_count", "regulatory_exposure", "rca_complexity", "priority")).build())
                .build();
    }

    private Tool recordImpactAssessmentTool() {
        return Tool.builder().name("record_impact_assessment")
                .description("Record the completed Impact Assessment for the Data Concern. Transitions the concern to IA Approved and sends a PHASE_TRANSITION_REQUEST to AGT-001 for Remediation. " +
                        "IMPORTANT: If overall_impact_score >= 8.0, the Orchestrator will escalate to human review.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string")))
                                .putAdditionalProperty("record_count", JsonValue.from(Map.of("type", "integer", "description", "Affected record count")))
                                .putAdditionalProperty("table_count", JsonValue.from(Map.of("type", "integer", "description", "Number of affected tables")))
                                .putAdditionalProperty("system_count", JsonValue.from(Map.of("type", "integer", "description", "Number of affected systems")))
                                .putAdditionalProperty("business_impact_score", JsonValue.from(Map.of("type", "number", "description", "Business impact 0.0–10.0")))
                                .putAdditionalProperty("downstream_systems", JsonValue.from(Map.of("type", "string", "description", "Comma-separated downstream system names")))
                                .putAdditionalProperty("regulatory_exposure", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("NONE", "LOW", "MEDIUM", "HIGH", "CRITICAL"))))
                                .putAdditionalProperty("financial_exposure_estimate", JsonValue.from(Map.of("type", "string", "description", "Financial exposure range, e.g. '$100K–$1M'")))
                                .putAdditionalProperty("historical_remediation_required", JsonValue.from(Map.of("type", "boolean")))
                                .putAdditionalProperty("overall_impact_score", JsonValue.from(Map.of("type", "number", "description", "Overall impact 0.0–10.0. If >=8.0, Orchestrator will escalate.")))
                                .putAdditionalProperty("impact_category", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("LOW", "MEDIUM", "HIGH", "CRITICAL"))))
                                .putAdditionalProperty("remediation_urgency", JsonValue.from(Map.of("type", "string",
                                        "enum", List.of("STANDARD", "EXPEDITED", "EMERGENCY"))))
                                .putAdditionalProperty("requires_executive_notification", JsonValue.from(Map.of("type", "boolean")))
                                .putAdditionalProperty("assessment_notes", JsonValue.from(Map.of("type", "string", "description", "Analyst notes")))
                                .build())
                        .required(List.of("concern_id", "record_count", "table_count", "system_count",
                                "business_impact_score", "regulatory_exposure", "financial_exposure_estimate",
                                "historical_remediation_required", "overall_impact_score", "impact_category",
                                "remediation_urgency", "requires_executive_notification")).build())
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

    private long getLongField(JsonValue input, String key) {
        try {
            Map<String, Object> map = input.convert(new TypeReference<Map<String, Object>>() {});
            if (map == null) return 0L;
            Object val = map.get(key);
            if (val instanceof Number) return ((Number) val).longValue();
            return val != null ? Long.parseLong(val.toString().replace(",", "")) : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private int getIntField(JsonValue input, String key) {
        return (int) getLongField(input, key);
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
