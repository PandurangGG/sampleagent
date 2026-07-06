package com.example.sampleagent.service;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.Model;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.sampleagent.model.DataIssueType;
import com.example.sampleagent.model.DataTicket;
import com.example.sampleagent.model.TicketSeverity;
import com.example.sampleagent.model.TicketStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Agentic service demonstrating key concepts from the agentic AI world:
 *
 *  1. ReAct (Reason+Act) loop  — Claude reasons about what tool to call next,
 *     acts by invoking it, observes the result, then reasons again.
 *  2. Multi-turn agentic loop  — conversation history grows each iteration;
 *     the loop runs until stop_reason=end_turn or max iterations.
 *  3. Tool use                 — 6 banking-domain tools Claude can call autonomously.
 *  4. Streaming variant        — pushes tokens in real-time via a Consumer<String>.
 *  5. Banking compliance domain — PII, SOX, GDPR, unauthorized access remediation.
 */
@Service
public class BankingAgentService {

    private static final int MAX_ITERATIONS = 12;

    private static final String SYSTEM_PROMPT = """
            You are an AI Banking Compliance Officer and Data Governance Specialist at a major retail bank.
            Your role is to systematically analyze banking data concern tickets, assess regulatory risk,
            and coordinate remediation to protect customers and ensure compliance.

            The bank must comply with these regulatory frameworks:
            - GDPR (EU General Data Protection Regulation) — 72-hour breach notification requirement
            - SOX (Sarbanes-Oxley Act) — financial data integrity and internal controls
            - CCPA (California Consumer Privacy Act) — consumer data rights
            - PCI-DSS (Payment Card Industry Data Security Standard) — cardholder data security
            - GLBA (Gramm-Leach-Bliley Act) — financial privacy safeguards

            For every ticket assigned to you, follow this systematic workflow:
            1. lookup_ticket — retrieve full details of the ticket
            2. classify_data_issue — classify the issue type and confirm/adjust severity
            3. check_compliance_rules — identify all applicable regulations and risk level
            4. generate_remediation_plan — create a concrete, time-bound remediation plan
            5. update_ticket_status — advance the ticket to IN_REMEDIATION or ESCALATED
            6. create_audit_log — record a summary for the compliance audit trail

            Be decisive and thorough. Banking data issues can result in multi-million dollar regulatory
            fines and reputational damage. Always complete the full workflow — do not stop after one tool call.
            If a ticket involves potential breach of personal data for more than 500 individuals under GDPR,
            flag the 72-hour notification requirement prominently.
            """;

    private final AnthropicClient client;
    private final TicketService ticketService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BankingAgentService(
            @Value("${anthropic.api.key}") String apiKey,
            TicketService ticketService) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).build();
        this.ticketService = ticketService;
    }

    // ── Blocking agentic analysis ──────────────────────────────────────────────

    public String analyzeTicket(String ticketId) {
        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Analyze and remediate banking data concern ticket: " + ticketId + ". " +
                         "Please complete the full compliance workflow.")
                .build());

        Message lastResponse = null;

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Message response = callClaude(messages);
            lastResponse = response;

            // Add the full assistant response (text + tool_use blocks) to history
            messages.add(buildAssistantMessageParam(response));

            if (StopReason.END_TURN.equals(response.stopReason().orElse(null))) {
                break;
            }
            if (StopReason.TOOL_USE.equals(response.stopReason().orElse(null))) {
                List<ContentBlockParam> results = executeTools(response, ticketId);
                messages.add(MessageParam.builder()
                        .role(MessageParam.Role.USER)
                        .contentOfBlockParams(results)
                        .build());
            } else {
                break; // max_tokens or unexpected stop
            }
        }

        return lastResponse != null ? extractText(lastResponse) : "Analysis complete.";
    }

    // ── Streaming agentic analysis ─────────────────────────────────────────────

    public void streamAnalysis(String ticketId, Consumer<String> onToken) {
        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Analyze and remediate banking data concern ticket: " + ticketId + ". " +
                         "Please complete the full compliance workflow.")
                .build());

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Message response = callClaude(messages);

            // Stream text and tool call notifications in real-time
            for (ContentBlock block : response.content()) {
                block.text().ifPresent(tb -> {
                    if (!tb.text().isBlank()) onToken.accept(tb.text());
                });
                block.toolUse().ifPresent(tu ->
                        onToken.accept("\n\n**[Agent calling tool: `" + tu.name() + "`]**\n\n")
                );
            }

            messages.add(buildAssistantMessageParam(response));

            if (StopReason.END_TURN.equals(response.stopReason().orElse(null))) break;

            if (StopReason.TOOL_USE.equals(response.stopReason().orElse(null))) {
                List<ContentBlockParam> results = executeTools(response, ticketId);
                messages.add(MessageParam.builder()
                        .role(MessageParam.Role.USER)
                        .contentOfBlockParams(results)
                        .build());
            } else {
                break;
            }
        }
    }

    // ── Claude API call ────────────────────────────────────────────────────────

    private Message callClaude(List<MessageParam> messages) {
        return client.messages().create(
                MessageCreateParams.builder()
                        .model(Model.of("claude-opus-4-8"))
                        .maxTokens(4096L)
                        .system(SYSTEM_PROMPT)
                        .addTool(lookupTicketTool())
                        .addTool(classifyDataIssueTool())
                        .addTool(checkComplianceRulesTool())
                        .addTool(generateRemediationPlanTool())
                        .addTool(updateTicketStatusTool())
                        .addTool(createAuditLogTool())
                        .messages(messages)
                        .build()
        );
    }

    // ── Tool execution dispatcher ──────────────────────────────────────────────

    private List<ContentBlockParam> executeTools(Message response, String contextTicketId) {
        List<ContentBlockParam> results = new ArrayList<>();
        for (ContentBlock block : response.content()) {
            block.toolUse().ifPresent(tu -> {
                // _input() returns the raw JsonValue (tool arguments)
                JsonValue input = tu._input();
                String ticketId = getField(input, "ticket_id");
                if (ticketId.isBlank()) ticketId = contextTicketId;
                final String resolvedId = ticketId;

                String result = switch (tu.name()) {
                    case "lookup_ticket" -> lookupTicket(resolvedId);
                    case "classify_data_issue" -> classifyDataIssue(
                            resolvedId,
                            getField(input, "issue_type"),
                            getField(input, "severity"));
                    case "check_compliance_rules" -> checkComplianceRules(
                            getField(input, "issue_type"),
                            getField(input, "affected_data"),
                            getField(input, "estimated_records"));
                    case "generate_remediation_plan" -> generateRemediationPlan(
                            resolvedId,
                            getField(input, "issue_type"),
                            getField(input, "severity"));
                    case "update_ticket_status" -> updateTicketStatus(
                            resolvedId,
                            getField(input, "new_status"),
                            getField(input, "summary"));
                    case "create_audit_log" -> createAuditLog(
                            resolvedId,
                            getField(input, "action"),
                            getField(input, "details"));
                    default -> toJson(Map.of("error", "Unknown tool: " + tu.name()));
                };

                results.add(ContentBlockParam.ofToolResult(
                        ToolResultBlockParam.builder()
                                .toolUseId(tu.id())
                                .content(result)
                                .build()
                ));
            });
        }
        return results;
    }

    // ── Banking domain tool implementations ───────────────────────────────────

    private String lookupTicket(String ticketId) {
        DataTicket ticket = ticketService.getById(ticketId);
        if (ticket == null) {
            return toJson(Map.of("error", "Ticket not found: " + ticketId));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", ticket.getId());
        result.put("title", ticket.getTitle());
        result.put("description", ticket.getDescription());
        result.put("reportedBy", ticket.getReportedBy());
        result.put("affectedSystem", ticket.getAffectedSystem());
        result.put("affectedDataSet", ticket.getAffectedDataSet());
        result.put("estimatedAffectedRecords", ticket.getEstimatedAffectedRecords());
        result.put("severity", ticket.getSeverity().name());
        result.put("status", ticket.getStatus().name());
        result.put("issueType", ticket.getIssueType().name());
        result.put("createdAt", ticket.getCreatedAt().toString());
        result.put("auditLogEntries", ticket.getAuditLog().size());
        return toJson(result);
    }

    private String classifyDataIssue(String ticketId, String issueType, String severity) {
        DataTicket ticket = ticketService.getById(ticketId);
        if (ticket == null) return toJson(Map.of("error", "Ticket not found"));
        try {
            ticket.setIssueType(DataIssueType.valueOf(
                    issueType.toUpperCase().replace("-", "_").replace(" ", "_")));
        } catch (IllegalArgumentException e) {
            ticket.setIssueType(DataIssueType.UNKNOWN);
        }
        try {
            ticket.setSeverity(TicketSeverity.valueOf(severity.toUpperCase()));
        } catch (IllegalArgumentException ignored) { }
        ticket.setStatus(TicketStatus.TRIAGING);
        ticketService.update(ticket);
        ticketService.addAuditLog(ticketId, "Classified: type=" + ticket.getIssueType() +
                ", severity=" + ticket.getSeverity());
        return toJson(Map.of(
                "status", "classified",
                "ticketId", ticketId,
                "issueType", ticket.getIssueType().name(),
                "severity", ticket.getSeverity().name(),
                "ticketStatus", ticket.getStatus().name()
        ));
    }

    private String checkComplianceRules(String issueType, String affectedData, String estimatedRecords) {
        long records = 0;
        try { records = Long.parseLong(estimatedRecords.replaceAll("[^0-9]", "")); }
        catch (NumberFormatException ignored) { }

        List<String> violations = new ArrayList<>();
        List<String> requirements = new ArrayList<>();
        String riskLevel;
        boolean notificationRequired = false;

        switch (issueType.toUpperCase().replace("-", "_").replace(" ", "_")) {
            case "PII_EXPOSURE" -> {
                violations.add("GDPR Art. 5(1)(f): integrity and confidentiality of personal data");
                violations.add("GDPR Art. 32: appropriate technical security measures required");
                violations.add("GLBA Safeguards Rule (16 CFR Part 314): protect customer financial data");
                violations.add("CCPA §1798.81.5: reasonable security procedures required");
                requirements.add("IMMEDIATE: Contain and isolate the exposure vector");
                requirements.add("Identify all affected individuals and data categories");
                requirements.add("Apply data masking or AES-256 encryption to sensitive fields");
                if (records > 500) {
                    requirements.add("GDPR Art. 33: Notify supervisory authority WITHIN 72 HOURS");
                    requirements.add("GDPR Art. 34: Notify affected individuals if high risk");
                    notificationRequired = true;
                }
                requirements.add("Document in Records of Processing Activities (ROPA)");
                riskLevel = "CRITICAL";
            }
            case "UNAUTHORIZED_ACCESS" -> {
                violations.add("GLBA Safeguards Rule: access controls must restrict unauthorized access");
                violations.add("PCI-DSS Req. 7: restrict access to need-to-know basis");
                violations.add("SOX §302/404: management must certify adequacy of internal controls");
                requirements.add("IMMEDIATE: Revoke all credentials for the unauthorized account");
                requirements.add("Forensic audit of accessed data — determine if exfiltration occurred");
                requirements.add("File SAR with FinCEN if financial data was accessed");
                if (records > 500) {
                    requirements.add("GDPR breach notification within 72 hours");
                    notificationRequired = true;
                }
                requirements.add("Remediate the access control gap (automated token revocation)");
                riskLevel = "CRITICAL";
            }
            case "COMPLIANCE_VIOLATION", "STALE_DATA" -> {
                violations.add("SOX §302: CEO/CFO must certify accuracy of financial statements");
                violations.add("SOX §404: material weaknesses in controls must be disclosed");
                violations.add("GAAP: financial data must reflect current, accurate information");
                requirements.add("Quantify financial impact of stale/incorrect data on reported figures");
                requirements.add("Determine if restatement of financial data is required");
                requirements.add("Escalate to Chief Compliance Officer and CFO immediately");
                requirements.add("Implement automated data freshness monitoring with alerting");
                riskLevel = records > 1000 ? "CRITICAL" : "HIGH";
            }
            case "DUPLICATE_RECORDS" -> {
                violations.add("GDPR Art. 5(1)(c): data minimization — no more data than necessary");
                violations.add("GDPR Art. 5(1)(d): accuracy — data must be kept accurate and current");
                requirements.add("Master data deduplication using deterministic matching");
                requirements.add("Freeze downstream systems from processing ambiguous records");
                requirements.add("Update all systems of record after deduplication");
                requirements.add("Implement dedup detection in the migration pipeline");
                riskLevel = "HIGH";
            }
            case "DATA_QUALITY" -> {
                violations.add("SOX §302: data accuracy impacts financial reporting integrity");
                violations.add("Internal data governance SLA: data quality thresholds must be maintained");
                requirements.add("Profile data to determine extent and root cause of quality issues");
                requirements.add("Quarantine affected records from downstream processing");
                requirements.add("Implement data quality validation rules at ingestion");
                riskLevel = "MEDIUM";
            }
            default -> {
                violations.add("General data governance policy violation");
                requirements.add("Investigate root cause per standard data remediation procedure");
                riskLevel = "MEDIUM";
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("issueType", issueType);
        result.put("riskLevel", riskLevel);
        result.put("estimatedRecordsImpacted", records);
        result.put("gdprNotificationRequired", notificationRequired);
        result.put("regulatoryViolations", violations);
        result.put("remediationRequirements", requirements);
        return toJson(result);
    }

    private String generateRemediationPlan(String ticketId, String issueType, String severity) {
        List<Map<String, String>> steps = new ArrayList<>();
        String timeline;
        boolean requiresApproval = "CRITICAL".equalsIgnoreCase(severity) || "HIGH".equalsIgnoreCase(severity);

        switch (issueType.toUpperCase().replace("-", "_").replace(" ", "_")) {
            case "PII_EXPOSURE" -> {
                steps.add(step("1", "IMMEDIATE: Disable write path to the logging system — stop new PII ingestion",
                        "Data Security Team", "2 hours"));
                steps.add(step("2", "Enumerate all partitions/files containing exposed PII",
                        "Data Engineering", "6 hours"));
                steps.add(step("3", "Apply AES-256 encryption or SHA-3 hashing to exposed PII fields",
                        "Engineering Team", "24 hours"));
                steps.add(step("4", "Rotate encryption keys and update key management policy",
                        "Security Ops", "24 hours"));
                steps.add(step("5", "File GDPR Art. 33 breach notification with supervisory authority",
                        "Privacy Officer / Legal", "72 hours"));
                steps.add(step("6", "Notify affected individuals if high risk (GDPR Art. 34)",
                        "Compliance / Customer Ops", "72 hours"));
                steps.add(step("7", "Root cause analysis: fix the logging pipeline to prevent PII leakage",
                        "Architecture Team", "7 days"));
                steps.add(step("8", "Third-party security audit of all data logging pipelines",
                        "CISO Office", "30 days"));
                timeline = "72 hours critical path; 30 days full remediation";
            }
            case "UNAUTHORIZED_ACCESS" -> {
                steps.add(step("1", "IMMEDIATE: Disable the contractor account and revoke all tokens",
                        "IAM Team", "1 hour"));
                steps.add(step("2", "Pull full access logs from SIEM for forensic review",
                        "Security SOC", "4 hours"));
                steps.add(step("3", "Determine if data was exfiltrated — check DLP alerts and network egress",
                        "Incident Response", "8 hours"));
                steps.add(step("4", "File SAR with FinCEN if financial data exfiltration is confirmed",
                        "Compliance / Legal", "24 hours"));
                steps.add(step("5", "Implement automated token revocation on project closure",
                        "IAM Platform Team", "14 days"));
                steps.add(step("6", "Quarterly access review process for all contractor accounts",
                        "IAM Governance", "30 days"));
                timeline = "1 hour critical path; 30 days full process fix";
            }
            case "STALE_DATA" -> {
                steps.add(step("1", "Update stale reference data with current values immediately",
                        "Data Ops", "4 hours"));
                steps.add(step("2", "Identify all records affected by the stale data",
                        "Loan Operations", "8 hours"));
                steps.add(step("3", "Calculate financial impact and determine if restatement is required",
                        "Finance / Actuarial", "2 days"));
                steps.add(step("4", "Escalate to CFO and CCO if SOX restatement is required",
                        "Chief Compliance Officer", "3 days"));
                steps.add(step("5", "Notify affected customers of any required corrections",
                        "Customer Operations", "5 days"));
                steps.add(step("6", "Implement automated data freshness monitoring with PagerDuty alerting",
                        "Data Engineering", "14 days"));
                timeline = "4 hours critical path; 14 days full prevention";
            }
            case "DUPLICATE_RECORDS" -> {
                steps.add(step("1", "Freeze creation of new records in the affected system",
                        "Data Ops", "2 hours"));
                steps.add(step("2", "Run deterministic matching to identify all duplicate pairs",
                        "Data Engineering", "24 hours"));
                steps.add(step("3", "Manual review of edge cases — data stewards resolve ambiguities",
                        "Data Stewards", "3 days"));
                steps.add(step("4", "Execute merge — preserve golden record, archive duplicates",
                        "Data Engineering", "5 days"));
                steps.add(step("5", "Propagate merged records to all downstream systems",
                        "Integration Team", "7 days"));
                steps.add(step("6", "Fix migration pipeline — add deduplication step at ingestion",
                        "Architecture Team", "14 days"));
                timeline = "2 hours containment; 14 days full resolution";
            }
            default -> {
                steps.add(step("1", "Investigate and document root cause",
                        "Data Team", "2 days"));
                steps.add(step("2", "Implement corrective data measures",
                        "Engineering", "7 days"));
                steps.add(step("3", "Verify resolution with data quality checks",
                        "QA / Compliance", "10 days"));
                timeline = "10 days";
            }
        }

        DataTicket ticket = ticketService.getById(ticketId);
        if (ticket != null) {
            ticket.setRemediationSummary(steps.size() + "-step plan for " + issueType +
                    " (severity: " + severity + "), timeline: " + timeline);
            ticket.setStatus(TicketStatus.IN_REMEDIATION);
            ticketService.update(ticket);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ticketId", ticketId);
        result.put("issueType", issueType);
        result.put("severity", severity);
        result.put("requiresManagementApproval", requiresApproval);
        result.put("estimatedTimeline", timeline);
        result.put("remediationSteps", steps);
        return toJson(result);
    }

    private String updateTicketStatus(String ticketId, String newStatus, String summary) {
        DataTicket ticket = ticketService.getById(ticketId);
        if (ticket == null) return toJson(Map.of("error", "Ticket not found"));
        String oldStatus = ticket.getStatus().name();
        try {
            ticket.setStatus(TicketStatus.valueOf(
                    newStatus.toUpperCase().replace("-", "_").replace(" ", "_")));
        } catch (IllegalArgumentException e) {
            return toJson(Map.of("error", "Invalid status: " + newStatus));
        }
        if (summary != null && !summary.isBlank()) ticket.setRemediationSummary(summary);
        ticketService.update(ticket);
        ticketService.addAuditLog(ticketId,
                "Status: " + oldStatus + " → " + ticket.getStatus().name() +
                (summary != null && !summary.isBlank() ? " | " + summary : ""));
        return toJson(Map.of(
                "ticketId", ticketId,
                "previousStatus", oldStatus,
                "currentStatus", ticket.getStatus().name(),
                "updatedAt", ticket.getUpdatedAt().toString()
        ));
    }

    private String createAuditLog(String ticketId, String action, String details) {
        ticketService.addAuditLog(ticketId, "COMPLIANCE_AUDIT | " + action + ": " + details);
        return toJson(Map.of(
                "ticketId", ticketId,
                "logged", true,
                "action", action,
                "timestamp", Instant.now().toString(),
                "message", "Audit entry recorded for regulatory compliance trail"
        ));
    }

    // ── Tool definitions ───────────────────────────────────────────────────────

    private Tool lookupTicketTool() {
        return Tool.builder()
                .name("lookup_ticket")
                .description("Look up a banking data concern ticket by ID. Returns full details " +
                             "including title, description, affected systems, estimated impacted " +
                             "records, severity, and current workflow status.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("ticket_id", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The ticket ID, e.g. TKT-001"
                                )))
                                .build())
                        .required(List.of("ticket_id"))
                        .build())
                .build();
    }

    private Tool classifyDataIssueTool() {
        return Tool.builder()
                .name("classify_data_issue")
                .description("Classify the type and severity of a data issue and update the ticket. " +
                             "Call this after reviewing ticket details to assign the correct classification.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("ticket_id", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The ticket ID to classify"
                                )))
                                .putAdditionalProperty("issue_type", JsonValue.from(Map.of(
                                        "type", "string",
                                        "enum", List.of("PII_EXPOSURE", "DATA_QUALITY",
                                                "DUPLICATE_RECORDS", "STALE_DATA",
                                                "COMPLIANCE_VIOLATION", "UNAUTHORIZED_ACCESS",
                                                "DATA_CORRUPTION", "UNKNOWN"),
                                        "description", "The data issue classification"
                                )))
                                .putAdditionalProperty("severity", JsonValue.from(Map.of(
                                        "type", "string",
                                        "enum", List.of("CRITICAL", "HIGH", "MEDIUM", "LOW"),
                                        "description", "Severity based on regulatory impact and affected records"
                                )))
                                .build())
                        .required(List.of("ticket_id", "issue_type", "severity"))
                        .build())
                .build();
    }

    private Tool checkComplianceRulesTool() {
        return Tool.builder()
                .name("check_compliance_rules")
                .description("Check applicable regulatory frameworks (GDPR, SOX, CCPA, PCI-DSS, GLBA) " +
                             "for this data issue. Returns violations, risk level, and mandatory actions.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("issue_type", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The classified issue type"
                                )))
                                .putAdditionalProperty("affected_data", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "Description of the affected data or systems"
                                )))
                                .putAdditionalProperty("estimated_records", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "Estimated number of affected records as a string"
                                )))
                                .build())
                        .required(List.of("issue_type", "affected_data"))
                        .build())
                .build();
    }

    private Tool generateRemediationPlanTool() {
        return Tool.builder()
                .name("generate_remediation_plan")
                .description("Generate a detailed, time-bound remediation plan with step-by-step actions, " +
                             "owner assignments, and deadlines. Updates the ticket to IN_REMEDIATION.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("ticket_id", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The ticket ID"
                                )))
                                .putAdditionalProperty("issue_type", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The classified issue type"
                                )))
                                .putAdditionalProperty("severity", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The severity level"
                                )))
                                .build())
                        .required(List.of("ticket_id", "issue_type", "severity"))
                        .build())
                .build();
    }

    private Tool updateTicketStatusTool() {
        return Tool.builder()
                .name("update_ticket_status")
                .description("Update the workflow status of a ticket. Use IN_REMEDIATION when a plan " +
                             "is active, ESCALATED if management sign-off is required.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("ticket_id", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The ticket ID"
                                )))
                                .putAdditionalProperty("new_status", JsonValue.from(Map.of(
                                        "type", "string",
                                        "enum", List.of("OPEN", "TRIAGING", "IN_REMEDIATION",
                                                "PENDING_APPROVAL", "RESOLVED", "ESCALATED", "CLOSED"),
                                        "description", "The new status"
                                )))
                                .putAdditionalProperty("summary", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "Brief summary of actions taken or reason for status change"
                                )))
                                .build())
                        .required(List.of("ticket_id", "new_status"))
                        .build())
                .build();
    }

    private Tool createAuditLogTool() {
        return Tool.builder()
                .name("create_audit_log")
                .description("Record an immutable compliance audit log entry. All remediation actions " +
                             "must be logged for GDPR, SOX, and internal audit trail requirements.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("ticket_id", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The ticket ID"
                                )))
                                .putAdditionalProperty("action", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "Short action label, e.g. PII_CONTAINMENT_INITIATED"
                                )))
                                .putAdditionalProperty("details", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "Full details of the action, decisions made, and outcome"
                                )))
                                .build())
                        .required(List.of("ticket_id", "action", "details"))
                        .build())
                .build();
    }

    // ── Message reconstruction ─────────────────────────────────────────────────

    /**
     * Convert a response Message into a MessageParam for the next agentic turn.
     * ContentBlock.toParam() handles both text and tool_use block conversion,
     * which is required so the API can match tool_result IDs to their tool_use IDs.
     */
    private MessageParam buildAssistantMessageParam(Message response) {
        List<ContentBlockParam> params = response.content().stream()
                .map(ContentBlock::toParam)
                .collect(Collectors.toList());

        if (params.isEmpty()) {
            return MessageParam.builder()
                    .role(MessageParam.Role.ASSISTANT)
                    .content("")
                    .build();
        }
        return MessageParam.builder()
                .role(MessageParam.Role.ASSISTANT)
                .contentOfBlockParams(params)
                .build();
    }

    // ── Utilities ──────────────────────────────────────────────────────────────

    private String extractText(Message response) {
        return response.content().stream()
                .flatMap(b -> b.text().stream())
                .map(tb -> tb.text())
                .filter(t -> !t.isBlank())
                .collect(Collectors.joining("\n\n"))
                .trim();
    }

    /**
     * Extract a string field from a JsonValue (tool input arguments).
     * Uses Jackson TypeReference conversion since JsonValue has no direct accessor methods.
     */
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

    private Map<String, String> step(String num, String action, String owner, String deadline) {
        Map<String, String> s = new LinkedHashMap<>();
        s.put("step", num);
        s.put("action", action);
        s.put("owner", owner);
        s.put("deadline", deadline);
        return s;
    }

    private String toJson(Object data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            return "{\"error\": \"serialization failed\"}";
        }
    }
}
