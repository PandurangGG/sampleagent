package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class DataConcern {
    private String id;
    private String title;
    private String description;

    // Lifecycle
    private Phase phase;
    private SubPhase subPhase;
    private DCStatus status;

    // Classification
    private String l0DataDomain;
    private String l1DataDomain;
    private String assignmentArea;
    private Priority priority;

    // Aging & SLA
    private int agingDays;
    private AgingStatus agingStatus;
    private int slaTargetDays;
    private Instant slaDueDate;

    // People
    private String submittedBy;
    private String assignedTo;

    // Related record IDs
    private List<String> subtaskIds = new ArrayList<>();
    private List<String> actionIds = new ArrayList<>();
    private String jiraIssueId;

    // Agent output references
    private String intakeScreeningId;
    private String rcaId;
    private String impactAssessmentId;
    private String remediationPlanId;
    private String dispositionId;
    private String closureId;

    // Full phase history
    private List<PhaseTransition> phaseHistory = new ArrayList<>();

    // Timestamps
    private Instant createdAt;
    private Instant updatedAt;
    private Instant closedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Phase getPhase() { return phase; }
    public void setPhase(Phase phase) { this.phase = phase; }
    public SubPhase getSubPhase() { return subPhase; }
    public void setSubPhase(SubPhase subPhase) { this.subPhase = subPhase; }
    public DCStatus getStatus() { return status; }
    public void setStatus(DCStatus status) { this.status = status; }
    public String getL0DataDomain() { return l0DataDomain; }
    public void setL0DataDomain(String l0DataDomain) { this.l0DataDomain = l0DataDomain; }
    public String getL1DataDomain() { return l1DataDomain; }
    public void setL1DataDomain(String l1DataDomain) { this.l1DataDomain = l1DataDomain; }
    public String getAssignmentArea() { return assignmentArea; }
    public void setAssignmentArea(String assignmentArea) { this.assignmentArea = assignmentArea; }
    public Priority getPriority() { return priority; }
    public void setPriority(Priority priority) { this.priority = priority; }
    public int getAgingDays() { return agingDays; }
    public void setAgingDays(int agingDays) { this.agingDays = agingDays; }
    public AgingStatus getAgingStatus() { return agingStatus; }
    public void setAgingStatus(AgingStatus agingStatus) { this.agingStatus = agingStatus; }
    public int getSlaTargetDays() { return slaTargetDays; }
    public void setSlaTargetDays(int slaTargetDays) { this.slaTargetDays = slaTargetDays; }
    public Instant getSlaDueDate() { return slaDueDate; }
    public void setSlaDueDate(Instant slaDueDate) { this.slaDueDate = slaDueDate; }
    public String getSubmittedBy() { return submittedBy; }
    public void setSubmittedBy(String submittedBy) { this.submittedBy = submittedBy; }
    public String getAssignedTo() { return assignedTo; }
    public void setAssignedTo(String assignedTo) { this.assignedTo = assignedTo; }
    public List<String> getSubtaskIds() { return subtaskIds; }
    public void setSubtaskIds(List<String> subtaskIds) { this.subtaskIds = subtaskIds; }
    public List<String> getActionIds() { return actionIds; }
    public void setActionIds(List<String> actionIds) { this.actionIds = actionIds; }
    public String getJiraIssueId() { return jiraIssueId; }
    public void setJiraIssueId(String jiraIssueId) { this.jiraIssueId = jiraIssueId; }
    public String getIntakeScreeningId() { return intakeScreeningId; }
    public void setIntakeScreeningId(String intakeScreeningId) { this.intakeScreeningId = intakeScreeningId; }
    public String getRcaId() { return rcaId; }
    public void setRcaId(String rcaId) { this.rcaId = rcaId; }
    public String getImpactAssessmentId() { return impactAssessmentId; }
    public void setImpactAssessmentId(String impactAssessmentId) { this.impactAssessmentId = impactAssessmentId; }
    public String getRemediationPlanId() { return remediationPlanId; }
    public void setRemediationPlanId(String remediationPlanId) { this.remediationPlanId = remediationPlanId; }
    public String getDispositionId() { return dispositionId; }
    public void setDispositionId(String dispositionId) { this.dispositionId = dispositionId; }
    public String getClosureId() { return closureId; }
    public void setClosureId(String closureId) { this.closureId = closureId; }
    public List<PhaseTransition> getPhaseHistory() { return phaseHistory; }
    public void setPhaseHistory(List<PhaseTransition> phaseHistory) { this.phaseHistory = phaseHistory; }
    public void addPhaseTransition(PhaseTransition transition) { this.phaseHistory.add(transition); }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getClosedAt() { return closedAt; }
    public void setClosedAt(Instant closedAt) { this.closedAt = closedAt; }
}
