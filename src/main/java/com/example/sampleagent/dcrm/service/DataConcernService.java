package com.example.sampleagent.dcrm.service;

import com.example.sampleagent.dcrm.model.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Service
public class DataConcernService {

    private final Map<String, DataConcern> concerns = new ConcurrentHashMap<>();
    private final Map<String, IntakeScreeningResult> screeningResults = new ConcurrentHashMap<>();
    private final Map<String, RcaReport> rcaReports = new ConcurrentHashMap<>();
    private final Map<String, ImpactAssessment> impactAssessments = new ConcurrentHashMap<>();
    private final Map<String, Subtask> subtasks = new ConcurrentHashMap<>();
    private final AtomicInteger idCounter = new AtomicInteger(144500);

    public DataConcernService() {
        seedConcerns();
    }

    // ── CRUD ──────────────────────────────────────────────────────────────────

    public DataConcern getById(String id) {
        return concerns.get(id);
    }

    public List<DataConcern> getAll() {
        return new ArrayList<>(concerns.values());
    }

    public DataConcern create(DataConcern c) {
        if (c.getId() == null || c.getId().isBlank()) {
            c.setId(String.valueOf(idCounter.getAndIncrement()));
        }
        Instant now = Instant.now();
        if (c.getCreatedAt() == null) c.setCreatedAt(now);
        c.setUpdatedAt(now);
        if (c.getStatus() == null) c.setStatus(DCStatus.OPEN);
        if (c.getPhase() == null) c.setPhase(Phase.INTAKE);
        if (c.getSubPhase() == null) c.setSubPhase(SubPhase.SCREEN);
        if (c.getPriority() == null) c.setPriority(Priority.P3);
        if (c.getAgingStatus() == null) c.setAgingStatus(AgingStatus.HEALTHY);
        c.setSlaTargetDays(c.getPriority().slaDays());
        c.setSlaDueDate(now.plus(c.getSlaTargetDays(), ChronoUnit.DAYS));
        concerns.put(c.getId(), c);
        return c;
    }

    public DataConcern update(DataConcern c) {
        c.setUpdatedAt(Instant.now());
        concerns.put(c.getId(), c);
        return c;
    }

    // ── Filtering ─────────────────────────────────────────────────────────────

    public List<DataConcern> query(Phase phase, SubPhase subPhase, Priority priority,
                                   AgingStatus agingStatus, String search,
                                   int page, int pageSize,
                                   String sortBy, boolean sortDesc) {
        List<DataConcern> result = concerns.values().stream()
                .filter(c -> phase == null || c.getPhase() == phase)
                .filter(c -> subPhase == null || c.getSubPhase() == subPhase)
                .filter(c -> priority == null || c.getPriority() == priority)
                .filter(c -> agingStatus == null || c.getAgingStatus() == agingStatus)
                .filter(c -> search == null || search.isBlank()
                        || c.getId().contains(search)
                        || (c.getTitle() != null && c.getTitle().toLowerCase().contains(search.toLowerCase())))
                .sorted(buildComparator(sortBy, sortDesc))
                .collect(Collectors.toList());

        int from = page * pageSize;
        if (from >= result.size()) return Collections.emptyList();
        return result.subList(from, Math.min(from + pageSize, result.size()));
    }

    public long countQuery(Phase phase, SubPhase subPhase, Priority priority,
                           AgingStatus agingStatus, String search) {
        return concerns.values().stream()
                .filter(c -> phase == null || c.getPhase() == phase)
                .filter(c -> subPhase == null || c.getSubPhase() == subPhase)
                .filter(c -> priority == null || c.getPriority() == priority)
                .filter(c -> agingStatus == null || c.getAgingStatus() == agingStatus)
                .filter(c -> search == null || search.isBlank()
                        || c.getId().contains(search)
                        || (c.getTitle() != null && c.getTitle().toLowerCase().contains(search.toLowerCase())))
                .count();
    }

    private Comparator<DataConcern> buildComparator(String sortBy, boolean sortDesc) {
        Comparator<DataConcern> cmp = switch (sortBy == null ? "createdAt" : sortBy) {
            case "id" -> Comparator.comparing(DataConcern::getId, Comparator.nullsLast(Comparator.naturalOrder()));
            case "priority" -> Comparator.comparing(c -> c.getPriority() == null ? "P4" : c.getPriority().name());
            case "agingDays" -> Comparator.comparingInt(DataConcern::getAgingDays);
            case "phase" -> Comparator.comparing(c -> c.getPhase() == null ? "" : c.getPhase().name());
            default -> Comparator.comparing(DataConcern::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()));
        };
        return sortDesc ? cmp.reversed() : cmp;
    }

    // ── Phase transition ───────────────────────────────────────────────────────

    public void applyTransition(String concernId, Phase toPhase, SubPhase toSubPhase,
                                 DCStatus newStatus, String triggeredBy, String notes) {
        DataConcern c = concerns.get(concernId);
        if (c == null) return;

        PhaseTransition t = new PhaseTransition();
        t.setConcernId(concernId);
        t.setFromPhase(c.getPhase());
        t.setToPhase(toPhase);
        t.setFromSubPhase(c.getSubPhase());
        t.setToSubPhase(toSubPhase);
        t.setTriggeredBy(triggeredBy);
        t.setTransitionType("AUTO");
        t.setNotes(notes);
        c.addPhaseTransition(t);

        c.setPhase(toPhase);
        c.setSubPhase(toSubPhase);
        c.setStatus(newStatus);
        c.setUpdatedAt(Instant.now());
        if (toPhase == Phase.CLOSED) c.setClosedAt(Instant.now());
        concerns.put(concernId, c);
    }

    // ── Screening / RCA / Impact stores ───────────────────────────────────────

    public void saveScreeningResult(IntakeScreeningResult r) {
        screeningResults.put(r.getId(), r);
        DataConcern c = concerns.get(r.getConcernId());
        if (c != null) {
            c.setIntakeScreeningId(r.getId());
            c.setUpdatedAt(Instant.now());
        }
    }

    public IntakeScreeningResult getScreeningResultForConcern(String concernId) {
        DataConcern c = concerns.get(concernId);
        if (c == null || c.getIntakeScreeningId() == null) return null;
        return screeningResults.get(c.getIntakeScreeningId());
    }

    public void saveRcaReport(RcaReport r) {
        rcaReports.put(r.getId(), r);
        DataConcern c = concerns.get(r.getConcernId());
        if (c != null) {
            c.setRcaId(r.getId());
            c.setUpdatedAt(Instant.now());
        }
    }

    public RcaReport getRcaReportForConcern(String concernId) {
        DataConcern c = concerns.get(concernId);
        if (c == null || c.getRcaId() == null) return null;
        return rcaReports.get(c.getRcaId());
    }

    public void saveImpactAssessment(ImpactAssessment ia) {
        impactAssessments.put(ia.getId(), ia);
        DataConcern c = concerns.get(ia.getConcernId());
        if (c != null) {
            c.setImpactAssessmentId(ia.getId());
            c.setUpdatedAt(Instant.now());
        }
    }

    public ImpactAssessment getImpactAssessmentForConcern(String concernId) {
        DataConcern c = concerns.get(concernId);
        if (c == null || c.getImpactAssessmentId() == null) return null;
        return impactAssessments.get(c.getImpactAssessmentId());
    }

    public void saveSubtask(Subtask s) {
        subtasks.put(s.getId(), s);
        DataConcern c = concerns.get(s.getConcernId());
        if (c != null && !c.getSubtaskIds().contains(s.getId())) {
            c.getSubtaskIds().add(s.getId());
            c.setUpdatedAt(Instant.now());
        }
    }

    public List<Subtask> getSubtasksForConcern(String concernId) {
        return subtasks.values().stream()
                .filter(s -> concernId.equals(s.getConcernId()))
                .collect(Collectors.toList());
    }

    // ── Dashboard counts ───────────────────────────────────────────────────────

    public Map<String, Long> phaseDistribution() {
        Map<String, Long> dist = new LinkedHashMap<>();
        for (Phase p : Phase.values()) {
            if (p == Phase.CLOSED) continue;
            dist.put(p.label, concerns.values().stream()
                    .filter(c -> c.getPhase() == p)
                    .count());
        }
        return dist;
    }

    public long countByStatus(DCStatus status) {
        return concerns.values().stream().filter(c -> c.getStatus() == status).count();
    }

    public long countActive() {
        return concerns.values().stream().filter(c -> c.getPhase() != Phase.CLOSED).count();
    }

    public long countClosed() {
        return concerns.values().stream().filter(c -> c.getPhase() == Phase.CLOSED).count();
    }

    public long countSubtasksByStatus(String status) {
        return subtasks.values().stream().filter(s -> status.equals(s.getStatus())).count();
    }

    // ── Seed data ─────────────────────────────────────────────────────────────

    private void seedConcerns() {
        Instant now = Instant.parse("2026-07-06T08:00:00Z");

        // --- INTAKE phase (8 concerns) ---
        concerns.put("144328", build("144328", "Customer PII exposed in analytics pipeline logs",
                "Customer Social Security Numbers and email addresses are being written to the analytics event stream without masking. Discovered during quarterly data quality audit.",
                Phase.INTAKE, SubPhase.SCREEN, DCStatus.IN_SCREENING,
                "Technology", "Foundational Services", "Data Engineering",
                Priority.P1, 34, now));

        concerns.put("144312", build("144312", "Duplicate account records post core-banking migration",
                "The Q2 migration from legacy Fiserv platform introduced ~4,200 duplicate customer account records. Downstream credit scoring is using conflicting data.",
                Phase.INTAKE, SubPhase.SCREEN, DCStatus.IN_SCREENING,
                "Finance", "Core Banking", "Finance Operations",
                Priority.P2, 12, now));

        concerns.put("144299", build("144299", "Missing data lineage metadata for reporting dataset",
                "The regulatory reporting dataset (DS-RPT-2024) has incomplete lineage metadata. Auditors flagged this during the June 2026 review.",
                Phase.INTAKE, SubPhase.SCREEN_RETURNED, DCStatus.RETURNED_TO_SUBMITTER,
                "Operations", "Customer Data", "Customer Operations",
                Priority.P3, 3, now));

        concerns.put("144445", build("144445", "Unauthorized access to mortgage data warehouse",
                "IAM logs show contractor CTR-9142 accessed mortgage customer financial data after contract end date. Estimated 2,800 records potentially exposed.",
                Phase.INTAKE, SubPhase.SCREEN, DCStatus.IN_SCREENING,
                "Technology", "Data Platform", "Data Engineering",
                Priority.P1, 38, now));

        concerns.put("144401", build("144401", "Stale FX rate data causing incorrect trade valuations",
                "Foreign exchange reference rates have not refreshed since July 1st. Approximately 340 trades are priced using stale rates as of today.",
                Phase.INTAKE, SubPhase.SCREEN, DCStatus.IN_SCREENING,
                "Finance", "Payments", "Payments Operations",
                Priority.P2, 5, now));

        concerns.put("144398", build("144398", "GDPR data retention policy breach in archive store",
                "Customer data in cold archive storage has exceeded the GDPR 7-year maximum retention period for ~18,000 records. Auto-deletion policy was misconfigured.",
                Phase.INTAKE, SubPhase.SCREEN_RETURNED, DCStatus.RETURNED_TO_SUBMITTER,
                "Risk", "Compliance", "Risk Management",
                Priority.P1, 42, now));

        concerns.put("144356", build("144356", "Inconsistent branch transaction codes post-system upgrade",
                "Branch banking transaction codes are inconsistent between old and new system formats after the July upgrade. Reconciliation is failing for 1,240 transactions.",
                Phase.INTAKE, SubPhase.SCREEN, DCStatus.IN_SCREENING,
                "Operations", "Branch Banking", "Branch Operations",
                Priority.P3, 20, now));

        concerns.put("144321", build("144321", "Incorrect customer segment labels in CRM data",
                "CRM data quality scan found 890 customers with incorrect segment labels (e.g., 'Premium' vs 'Standard'), affecting targeted campaign eligibility.",
                Phase.INTAKE, SubPhase.SCREEN, DCStatus.IN_SCREENING,
                "Technology", "Analytics", "Data Analytics",
                Priority.P2, 8, now));

        // --- RCA phase (8 concerns) ---
        concerns.put("143897", build("143897", "Payment gateway timeout causing data inconsistency",
                "Payment gateway timeouts between 2026-06-01 and 2026-06-15 resulted in 680 transactions in an indeterminate state. Root cause analysis in progress.",
                Phase.RCA, SubPhase.RCA_IN_PROGRESS, DCStatus.IN_RCA,
                "Technology", "Data Platform", "Data Engineering",
                Priority.P1, 45, now));

        concerns.put("143812", build("143812", "KYC verification data out of sync with regulatory feed",
                "KYC data for 3,100 customers is out of sync with the regulatory AML feed due to an ETL job failure on June 22nd.",
                Phase.RCA, SubPhase.RCA_IN_PROGRESS, DCStatus.IN_RCA,
                "Finance", "Core Banking", "Finance Operations",
                Priority.P2, 18, now));

        concerns.put("143776", build("143776", "Cross-border transaction data truncated during migration",
                "Cross-border transaction SWIFT message fields are being truncated to 140 characters. Root cause under review by architecture team.",
                Phase.RCA, SubPhase.RCA_REVIEW, DCStatus.RCA_UNDER_REVIEW,
                "Operations", "Customer Data", "Customer Operations",
                Priority.P1, 52, now));

        concerns.put("143945", build("143945", "Incorrect interest accrual calculation for savings products",
                "Savings account interest accrual calculations have an off-by-one day error in the compounding logic for 2,200 accounts.",
                Phase.RCA, SubPhase.RCA_IN_PROGRESS, DCStatus.IN_RCA,
                "Technology", "Analytics", "Data Analytics",
                Priority.P3, 7, now));

        concerns.put("143811", build("143811", "Regulatory capital ratio data discrepancy in Pillar 3 report",
                "Pillar 3 regulatory report shows a 0.3% discrepancy in Tier 1 capital ratio versus internal calculation. Under formal RCA review.",
                Phase.RCA, SubPhase.RCA_REVIEW, DCStatus.RCA_UNDER_REVIEW,
                "Finance", "Payments", "Payments Operations",
                Priority.P2, 22, now));

        concerns.put("143699", build("143699", "PCI-DSS cardholder data found in non-compliant storage",
                "Security scan identified PAN (Primary Account Number) data stored in an S3 bucket without the required encryption. Affects 5,400 cardholder records.",
                Phase.RCA, SubPhase.RCA_IN_PROGRESS, DCStatus.IN_RCA,
                "Risk", "Compliance", "Risk Management",
                Priority.P1, 61, now));

        concerns.put("143750", build("143750", "Loan origination data not syncing to credit bureau feed",
                "New loan originations from the past 10 days are not being transmitted to the credit bureau feed due to a connector misconfiguration.",
                Phase.RCA, SubPhase.RCA_IN_PROGRESS, DCStatus.IN_RCA,
                "Operations", "Branch Banking", "Branch Operations",
                Priority.P2, 10, now));

        concerns.put("143802", build("143802", "Data masking gaps in test environment for PII fields",
                "PII fields (SSN, DOB, account numbers) are not fully masked in the UAT environment. Developers have access to real customer data.",
                Phase.RCA, SubPhase.RCA_REVIEW, DCStatus.RCA_UNDER_REVIEW,
                "Technology", "Foundational Services", "Data Engineering",
                Priority.P3, 25, now));

        // --- Impact Assessment (1 concern) ---
        concerns.put("143201", build("143201", "Core banking GL reconciliation failures impacting financial close",
                "General Ledger reconciliation between core banking and the financial reporting system has been failing for 48 hours, impacting month-end financial close.",
                Phase.IMPACT_ASSESSMENT, SubPhase.IA_IN_PROGRESS, DCStatus.IN_IMPACT_ASSESSMENT,
                "Finance", "Core Banking", "Finance Operations",
                Priority.P2, 30, now));

        // --- Remediation (1 concern) ---
        concerns.put("142988", build("142988", "Historical transaction records missing audit timestamps",
                "3.2M historical transaction records are missing required audit timestamps due to a schema migration error in 2025. Remediation plan active.",
                Phase.REMEDIATION, SubPhase.IN_EXECUTION, DCStatus.IN_REMEDIATION,
                "Technology", "Data Platform", "Data Engineering",
                Priority.P1, 15, now));

        // --- Disposition (1 concern) ---
        concerns.put("141745", build("141745", "Data residency violation for EU customer records",
                "EU customer payment records were routed through US data centers in violation of GDPR data residency requirements. Remediation verified.",
                Phase.DISPOSITION, SubPhase.UNDER_REVIEW, DCStatus.IN_DISPOSITION,
                "Finance", "Payments", "Payments Operations",
                Priority.P2, 7, now));

        // --- Closure Review (1 concern) ---
        concerns.put("141203", build("141203", "Stale data in product catalog affecting pricing engine",
                "Product catalog had stale pricing rules causing incorrect fee calculations for 420 customers. All corrections applied and validated.",
                Phase.CLOSURE_REVIEW, SubPhase.FINAL_REVIEW, DCStatus.IN_CLOSURE_REVIEW,
                "Operations", "Customer Data", "Customer Operations",
                Priority.P3, 4, now));

        // --- Closed (2 concerns) ---
        concerns.put("140001", buildClosed("140001", "Unencrypted backup files on decommissioned server",
                "Backup files containing customer data were found unencrypted on a decommissioned server. All files securely deleted and audit trail created.",
                "Technology", "Data Platform", "Data Engineering", now));

        concerns.put("139847", buildClosed("139847", "Duplicate transactions in payments ledger",
                "Idempotency bug in payments service caused 180 duplicate ledger entries. All duplicates reversed and root cause patched.",
                "Finance", "Core Banking", "Finance Operations", now));
    }

    private DataConcern build(String id, String title, String description,
                               Phase phase, SubPhase subPhase, DCStatus status,
                               String l0, String l1, String area,
                               Priority priority, int agingDays, Instant now) {
        DataConcern c = new DataConcern();
        c.setId(id);
        c.setTitle(title);
        c.setDescription(description);
        c.setPhase(phase);
        c.setSubPhase(subPhase);
        c.setStatus(status);
        c.setL0DataDomain(l0);
        c.setL1DataDomain(l1);
        c.setAssignmentArea(area);
        c.setPriority(priority);
        c.setAgingDays(agingDays);
        c.setAgingStatus(AgingStatus.compute(agingDays, priority));
        c.setSlaTargetDays(priority.slaDays());
        c.setSubmittedBy("system@dcrm.internal");
        c.setAssignedTo(area.toLowerCase().replace(" ", ".") + "@org.internal");
        Instant created = now.minus(agingDays, ChronoUnit.DAYS);
        c.setCreatedAt(created);
        c.setUpdatedAt(now.minus(1, ChronoUnit.HOURS));
        c.setSlaDueDate(created.plus(priority.slaDays(), ChronoUnit.DAYS));
        return c;
    }

    private DataConcern buildClosed(String id, String title, String description,
                                     String l0, String l1, String area, Instant now) {
        DataConcern c = new DataConcern();
        c.setId(id);
        c.setTitle(title);
        c.setDescription(description);
        c.setPhase(Phase.CLOSED);
        c.setSubPhase(SubPhase.CLOSED);
        c.setStatus(DCStatus.CLOSED);
        c.setL0DataDomain(l0);
        c.setL1DataDomain(l1);
        c.setAssignmentArea(area);
        c.setPriority(Priority.P2);
        c.setAgingDays(0);
        c.setAgingStatus(AgingStatus.HEALTHY);
        c.setSubmittedBy("system@dcrm.internal");
        Instant created = now.minus(90, ChronoUnit.DAYS);
        Instant closed = now.minus(10, ChronoUnit.DAYS);
        c.setCreatedAt(created);
        c.setUpdatedAt(closed);
        c.setClosedAt(closed);
        return c;
    }
}
