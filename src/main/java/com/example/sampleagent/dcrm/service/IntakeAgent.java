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
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * AGT-002 — DCRM Intake Screening Agent.
 *
 * First-pass classification and validation of new Data Concerns.
 * Uses a ReAct loop to validate metadata, classify domain, detect duplicates,
 * calculate SLA, and set Sub Phase to Screen (PASS) or Screen Returned (RETURN).
 */
@Service
public class IntakeAgent {

    private static final int MAX_ITERATIONS = 10;
    private static final String AGENT_ID = "AGT-002";

    private static final String SYSTEM_PROMPT = """
            You are the DCRM Intake Screening Agent (AGT-002). You perform the first-pass validation
            and classification of new Data Concerns.

            For each Data Concern assigned to you, follow this systematic workflow:
            1. Call get_concern_details() to read the full concern
            2. Call validate_metadata() to check for missing or invalid fields
            3. Call classify_domain() to determine L0 and L1 data domain
            4. Call check_for_duplicates() to detect if a similar concern already exists
            5. Call calculate_sla() to set the appropriate SLA target based on priority and domain
            6. Call record_screening_result() with your final PASS or RETURN decision

            Decision rules:
            - PASS (sub_phase = "Screen"):
              * All required fields present: title, description, submittedBy
              * Description is substantive (>50 characters)
              * No exact duplicates found
              * Domain can be classified with confidence >= 0.75

            - RETURN (sub_phase = "Screen Returned"):
              * Required fields missing
              * Description too vague or insufficient
              * Potential duplicate already under active remediation

            For PASS: assign appropriate priority (P1=critical/regulatory breach, P2=high risk,
            P3=medium data quality, P4=low/cosmetic). Assign to the correct team based on L0/L1 domain.

            Always record the screening result — this is required for the Orchestrator to approve
            the Intake → RCA phase transition.
            """;

    private final AnthropicClient client;
    private final DataConcernService dataService;
    private final AgentMessageBus messageBus;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public IntakeAgent(
            @Value("${anthropic.api.key}") String apiKey,
            DataConcernService dataService,
            AgentMessageBus messageBus) {
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey).build();
        this.dataService = dataService;
        this.messageBus = messageBus;
    }

    // ── Entry point ────────────────────────────────────────────────────────────

    public String screenConcern(String concernId) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return "{\"error\": \"Concern not found: " + concernId + "\"}";

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Screen Data Concern " + concernId + " '" + c.getTitle() + "'. " +
                         "Validate its metadata, classify the data domain, check for duplicates, " +
                         "calculate SLA, and record your PASS or RETURN screening decision.")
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

        return lastResponse != null ? extractText(lastResponse) : "Intake screening complete.";
    }

    public void streamScreening(String concernId, java.util.function.Consumer<String> onToken) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) { onToken.accept("[ERROR] Concern not found: " + concernId); return; }

        List<MessageParam> messages = new ArrayList<>();
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content("Screen Data Concern " + concernId + " '" + c.getTitle() + "'. " +
                         "Validate metadata, classify domain, check duplicates, calculate SLA, record result.")
                .build());

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            Message response = callClaude(messages);
            for (ContentBlock block : response.content()) {
                block.text().ifPresent(tb -> { if (!tb.text().isBlank()) onToken.accept(tb.text()); });
                block.toolUse().ifPresent(tu -> onToken.accept("\n\n**[Intake Agent calling: `" + tu.name() + "`]**\n\n"));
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
                        .addTool(validateMetadataTool())
                        .addTool(classifyDomainTool())
                        .addTool(checkDuplicatesTool())
                        .addTool(calculateSlaTool())
                        .addTool(recordScreeningResultTool())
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
                    case "validate_metadata" -> validateMetadata(concernId);
                    case "classify_domain" -> classifyDomain(concernId,
                            getField(input, "title"), getField(input, "description"));
                    case "check_for_duplicates" -> checkForDuplicates(concernId, getField(input, "title"));
                    case "calculate_sla" -> calculateSla(concernId, getField(input, "priority"));
                    case "record_screening_result" -> recordScreeningResult(
                            concernId,
                            getField(input, "result"),
                            getField(input, "l0_domain"),
                            getField(input, "l1_domain"),
                            getField(input, "assignment_area"),
                            getField(input, "missing_fields"),
                            getField(input, "duplicate_ids"),
                            getField(input, "priority"),
                            getField(input, "screening_notes"),
                            getDoubleField(input, "confidence_score"));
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
        r.put("l0DataDomain", c.getL0DataDomain());
        r.put("l1DataDomain", c.getL1DataDomain());
        r.put("assignmentArea", c.getAssignmentArea());
        r.put("submittedBy", c.getSubmittedBy());
        r.put("agingDays", c.getAgingDays());
        r.put("createdAt", c.getCreatedAt() != null ? c.getCreatedAt().toString() : null);
        r.put("intakeScreeningId", c.getIntakeScreeningId());
        return toJson(r);
    }

    private String validateMetadata(String concernId) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found"));

        List<String> missing = new ArrayList<>();
        List<String> issues = new ArrayList<>();

        if (c.getTitle() == null || c.getTitle().isBlank()) missing.add("title");
        if (c.getDescription() == null || c.getDescription().isBlank()) missing.add("description");
        if (c.getSubmittedBy() == null || c.getSubmittedBy().isBlank()) missing.add("submittedBy");

        if (c.getDescription() != null && c.getDescription().length() < 50)
            issues.add("description is too brief (<50 chars) — more detail required");
        if (c.getL0DataDomain() == null && c.getDescription() != null && c.getDescription().length() > 0)
            issues.add("l0DataDomain not set — will attempt classification from description");

        return toJson(Map.of(
                "complete", missing.isEmpty(),
                "missingFields", missing,
                "issues", issues,
                "titlePresent", c.getTitle() != null && !c.getTitle().isBlank(),
                "descriptionLength", c.getDescription() != null ? c.getDescription().length() : 0,
                "submittedByPresent", c.getSubmittedBy() != null && !c.getSubmittedBy().isBlank()));
    }

    private String classifyDomain(String concernId, String title, String description) {
        DataConcern c = dataService.getById(concernId);
        String text = ((title != null ? title : "") + " " + (description != null ? description : "")).toLowerCase();

        String l0 = "Technology";
        String l1 = "Data Platform";
        String area = "Data Engineering";
        double confidence = 0.85;

        if (text.contains("payment") || text.contains("transaction") || text.contains("fx") || text.contains("trade")) {
            l0 = "Finance"; l1 = "Payments"; area = "Payments Operations";
        } else if (text.contains("loan") || text.contains("credit") || text.contains("mortgage") || text.contains("core banking")) {
            l0 = "Finance"; l1 = "Core Banking"; area = "Finance Operations";
        } else if (text.contains("customer") || text.contains("crm") || text.contains("kyc")) {
            l0 = "Operations"; l1 = "Customer Data"; area = "Customer Operations";
        } else if (text.contains("branch") || text.contains("reconcili")) {
            l0 = "Operations"; l1 = "Branch Banking"; area = "Branch Operations";
        } else if (text.contains("compliance") || text.contains("regulatory") || text.contains("gdpr") || text.contains("pci") || text.contains("sox")) {
            l0 = "Risk"; l1 = "Compliance"; area = "Risk Management";
        } else if (text.contains("analytics") || text.contains("report") || text.contains("dashboard")) {
            l0 = "Technology"; l1 = "Analytics"; area = "Data Analytics";
        } else if (text.contains("pipeline") || text.contains("infrastructure") || text.contains("foundational")) {
            l0 = "Technology"; l1 = "Foundational Services"; area = "Data Engineering";
        }

        if (c != null) {
            if (c.getL0DataDomain() == null || c.getL0DataDomain().isBlank()) c.setL0DataDomain(l0);
            if (c.getL1DataDomain() == null || c.getL1DataDomain().isBlank()) c.setL1DataDomain(l1);
            if (c.getAssignmentArea() == null || c.getAssignmentArea().isBlank()) c.setAssignmentArea(area);
            dataService.update(c);
        }

        return toJson(Map.of(
                "classifiedL0Domain", l0,
                "classifiedL1Domain", l1,
                "assignmentArea", area,
                "confidence", confidence,
                "reasoning", "Classified based on keyword analysis of title and description"));
    }

    private String checkForDuplicates(String concernId, String title) {
        List<DataConcern> all = dataService.getAll();
        DataConcern current = dataService.getById(concernId);
        String titleLower = title != null ? title.toLowerCase() : "";

        List<String> similar = all.stream()
                .filter(c -> !c.getId().equals(concernId))
                .filter(c -> c.getPhase() != Phase.CLOSED)
                .filter(c -> {
                    if (c.getTitle() == null) return false;
                    String otherTitle = c.getTitle().toLowerCase();
                    String[] words = titleLower.split("\\s+");
                    long matches = Arrays.stream(words).filter(w -> w.length() > 4 && otherTitle.contains(w)).count();
                    return words.length > 0 && (double) matches / words.length > 0.4;
                })
                .map(DataConcern::getId)
                .limit(5)
                .collect(Collectors.toList());

        return toJson(Map.of(
                "duplicatesFound", !similar.isEmpty(),
                "similarConcernIds", similar,
                "checkedAgainst", all.size() - 1,
                "recommendation", similar.isEmpty()
                        ? "No significant duplicates found — proceed with screening"
                        : "Review similar concerns before proceeding: " + similar));
    }

    private String calculateSla(String concernId, String priorityStr) {
        DataConcern c = dataService.getById(concernId);
        Priority priority;
        try {
            priority = Priority.valueOf(priorityStr.toUpperCase());
        } catch (Exception e) {
            priority = c != null && c.getPriority() != null ? c.getPriority() : Priority.P3;
        }

        int slaDays = priority.slaDays();
        Instant dueDate = Instant.now().plus(slaDays, ChronoUnit.DAYS);

        if (c != null) {
            c.setPriority(priority);
            c.setSlaTargetDays(slaDays);
            c.setSlaDueDate(dueDate);
            dataService.update(c);
        }

        return toJson(Map.of(
                "priority", priority.name(),
                "slaTargetDays", slaDays,
                "warningThresholdDays", priority.warningThresholdDays(),
                "slaDueDate", dueDate.toString(),
                "message", "SLA set: concern must be resolved within " + slaDays + " days"));
    }

    @SuppressWarnings("unchecked")
    private String recordScreeningResult(String concernId, String result, String l0Domain,
                                          String l1Domain, String assignmentArea,
                                          String missingFieldsStr, String duplicateIdsStr,
                                          String priorityStr, String screeningNotes,
                                          double confidenceScore) {
        DataConcern c = dataService.getById(concernId);
        if (c == null) return toJson(Map.of("error", "Not found: " + concernId));

        boolean isPass = "PASS".equalsIgnoreCase(result);

        Priority priority;
        try { priority = Priority.valueOf(priorityStr.toUpperCase()); }
        catch (Exception e) { priority = c.getPriority() != null ? c.getPriority() : Priority.P3; }

        List<String> missingFields = parseCsvList(missingFieldsStr);
        List<String> duplicateIds = parseCsvList(duplicateIdsStr);

        IntakeScreeningResult sr = new IntakeScreeningResult();
        sr.setConcernId(concernId);
        sr.setScreeningResult(isPass ? "PASS" : "RETURN");
        sr.setAssignedSubPhase(isPass ? SubPhase.SCREEN : SubPhase.SCREEN_RETURNED);
        sr.setClassifiedL0Domain(l0Domain.isBlank() ? c.getL0DataDomain() : l0Domain);
        sr.setClassifiedL1Domain(l1Domain.isBlank() ? c.getL1DataDomain() : l1Domain);
        sr.setAssignmentArea(assignmentArea.isBlank() ? c.getAssignmentArea() : assignmentArea);
        sr.setMissingFields(missingFields);
        sr.setDuplicateIds(duplicateIds);
        sr.setPriority(priority);
        sr.setSlaDueDate(c.getSlaDueDate());
        sr.setScreeningNotes(screeningNotes);
        sr.setConfidenceScore(confidenceScore > 0 ? confidenceScore : 0.85);

        dataService.saveScreeningResult(sr);

        // Update the concern state
        c.setPriority(priority);
        c.setSubPhase(isPass ? SubPhase.SCREEN : SubPhase.SCREEN_RETURNED);
        c.setStatus(isPass ? DCStatus.IN_SCREENING : DCStatus.RETURNED_TO_SUBMITTER);
        if (!l0Domain.isBlank()) c.setL0DataDomain(l0Domain);
        if (!l1Domain.isBlank()) c.setL1DataDomain(l1Domain);
        if (!assignmentArea.isBlank()) c.setAssignmentArea(assignmentArea);
        dataService.update(c);

        // Notify Orchestrator if PASS
        if (isPass) {
            messageBus.publish(AGENT_ID, "AGT-001", MessageType.PHASE_TRANSITION_REQUEST,
                    concernId, Map.of(
                            "fromPhase", Phase.INTAKE.label,
                            "toPhase", Phase.RCA.label,
                            "screeningResultId", sr.getId(),
                            "confidence", sr.getConfidenceScore()));
        } else {
            messageBus.publish(AGENT_ID, "AGT-011", MessageType.INFO,
                    concernId, Map.of(
                            "action", "RESUBMISSION_REQUEST",
                            "missingFields", missingFields,
                            "notes", screeningNotes));
        }

        return toJson(Map.of(
                "recorded", true,
                "screeningResultId", sr.getId(),
                "concernId", concernId,
                "result", isPass ? "PASS" : "RETURN",
                "subPhase", sr.getAssignedSubPhase().label,
                "nextAction", isPass
                        ? "PHASE_TRANSITION_REQUEST sent to Orchestrator (AGT-001) for Intake → RCA"
                        : "RESUBMISSION_REQUEST sent to Notification Agent (AGT-011)",
                "timestamp", Instant.now().toString()));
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

    // ── Tool definitions ───────────────────────────────────────────────────────

    private Tool getConcernDetailsTool() {
        return Tool.builder().name("get_concern_details")
                .description("Retrieve full details of a Data Concern including title, description, domain, priority, and current screening state.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .build())
                        .required(List.of("concern_id")).build())
                .build();
    }

    private Tool validateMetadataTool() {
        return Tool.builder().name("validate_metadata")
                .description("Check if the Data Concern has all required fields: title, description (>50 chars), submittedBy. Returns missing fields and data quality issues.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .build())
                        .required(List.of("concern_id")).build())
                .build();
    }

    private Tool classifyDomainTool() {
        return Tool.builder().name("classify_domain")
                .description("Classify the L0 and L1 data domain for a concern based on its title and description. Returns domain labels and assignment area.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("title", JsonValue.from(Map.of("type", "string", "description", "Concern title")))
                                .putAdditionalProperty("description", JsonValue.from(Map.of("type", "string", "description", "Concern description")))
                                .build())
                        .required(List.of("concern_id", "title", "description")).build())
                .build();
    }

    private Tool checkDuplicatesTool() {
        return Tool.builder().name("check_for_duplicates")
                .description("Check if similar active Data Concerns already exist to avoid duplicate work. Returns list of similar concern IDs if found.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The concern to check for")))
                                .putAdditionalProperty("title", JsonValue.from(Map.of("type", "string", "description", "Title to match against")))
                                .build())
                        .required(List.of("concern_id", "title")).build())
                .build();
    }

    private Tool calculateSlaTool() {
        return Tool.builder().name("calculate_sla")
                .description("Calculate and set the SLA due date for a concern based on priority. P1=5 days, P2=15 days, P3=30 days, P4=60 days.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string", "description", "The Data Concern ID")))
                                .putAdditionalProperty("priority", JsonValue.from(Map.of("type", "string", "enum", List.of("P1", "P2", "P3", "P4"), "description", "Assigned priority")))
                                .build())
                        .required(List.of("concern_id", "priority")).build())
                .build();
    }

    private Tool recordScreeningResultTool() {
        return Tool.builder().name("record_screening_result")
                .description("Record the final intake screening decision. PASS advances to RCA; RETURN sends resubmission request to submitter. This triggers the Orchestrator.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("concern_id", JsonValue.from(Map.of("type", "string")))
                                .putAdditionalProperty("result", JsonValue.from(Map.of("type", "string", "enum", List.of("PASS", "RETURN"), "description", "Screening decision")))
                                .putAdditionalProperty("l0_domain", JsonValue.from(Map.of("type", "string", "description", "Classified L0 data domain")))
                                .putAdditionalProperty("l1_domain", JsonValue.from(Map.of("type", "string", "description", "Classified L1 data domain")))
                                .putAdditionalProperty("assignment_area", JsonValue.from(Map.of("type", "string", "description", "Team/area responsible")))
                                .putAdditionalProperty("missing_fields", JsonValue.from(Map.of("type", "string", "description", "Comma-separated missing field names, or 'none'")))
                                .putAdditionalProperty("duplicate_ids", JsonValue.from(Map.of("type", "string", "description", "Comma-separated duplicate concern IDs, or 'none'")))
                                .putAdditionalProperty("priority", JsonValue.from(Map.of("type", "string", "enum", List.of("P1", "P2", "P3", "P4"))))
                                .putAdditionalProperty("screening_notes", JsonValue.from(Map.of("type", "string", "description", "Rationale for the PASS or RETURN decision")))
                                .putAdditionalProperty("confidence_score", JsonValue.from(Map.of("type", "number", "description", "Confidence 0.0-1.0 in classification")))
                                .build())
                        .required(List.of("concern_id", "result", "l0_domain", "l1_domain", "assignment_area", "priority", "screening_notes", "confidence_score")).build())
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

    private String toJson(Object data) {
        try { return objectMapper.writeValueAsString(data); }
        catch (Exception e) { return "{\"error\": \"serialization failed\"}"; }
    }
}
