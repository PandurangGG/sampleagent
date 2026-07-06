package com.example.sampleagent.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class DataTicket {

    private String id;
    private String title;
    private String description;
    private String reportedBy;
    private String affectedSystem;
    private String affectedDataSet;
    private long estimatedAffectedRecords;
    private TicketSeverity severity;
    private TicketStatus status;
    private DataIssueType issueType;
    private Instant createdAt;
    private Instant updatedAt;
    private List<String> auditLog = new ArrayList<>();
    private String remediationSummary;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getReportedBy() { return reportedBy; }
    public void setReportedBy(String reportedBy) { this.reportedBy = reportedBy; }

    public String getAffectedSystem() { return affectedSystem; }
    public void setAffectedSystem(String affectedSystem) { this.affectedSystem = affectedSystem; }

    public String getAffectedDataSet() { return affectedDataSet; }
    public void setAffectedDataSet(String affectedDataSet) { this.affectedDataSet = affectedDataSet; }

    public long getEstimatedAffectedRecords() { return estimatedAffectedRecords; }
    public void setEstimatedAffectedRecords(long estimatedAffectedRecords) {
        this.estimatedAffectedRecords = estimatedAffectedRecords;
    }

    public TicketSeverity getSeverity() { return severity; }
    public void setSeverity(TicketSeverity severity) { this.severity = severity; }

    public TicketStatus getStatus() { return status; }
    public void setStatus(TicketStatus status) { this.status = status; }

    public DataIssueType getIssueType() { return issueType; }
    public void setIssueType(DataIssueType issueType) { this.issueType = issueType; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public List<String> getAuditLog() { return auditLog; }
    public void setAuditLog(List<String> auditLog) { this.auditLog = auditLog; }
    public void addAuditEntry(String entry) { this.auditLog.add(entry); }

    public String getRemediationSummary() { return remediationSummary; }
    public void setRemediationSummary(String remediationSummary) {
        this.remediationSummary = remediationSummary;
    }
}
