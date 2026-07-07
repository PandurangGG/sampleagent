package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class Subtask {
    private String id;
    private String concernId;
    private String title;
    private String description;
    private String status; // OPEN | IN_PROGRESS | BLOCKED | COMPLETE | CANCELLED
    private Priority priority;
    private String assignedTo;
    private String assignmentArea;
    private List<String> dependencies;
    private Instant dueDate;
    private List<String> verificationCriteria;
    private int estimatedHours;
    private int actualHours;
    private String jiraIssueId;
    private Instant createdAt;
    private Instant completedAt;

    public Subtask() {
        this.id = UUID.randomUUID().toString();
        this.createdAt = Instant.now();
        this.status = "OPEN";
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getConcernId() { return concernId; }
    public void setConcernId(String concernId) { this.concernId = concernId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Priority getPriority() { return priority; }
    public void setPriority(Priority priority) { this.priority = priority; }
    public String getAssignedTo() { return assignedTo; }
    public void setAssignedTo(String assignedTo) { this.assignedTo = assignedTo; }
    public String getAssignmentArea() { return assignmentArea; }
    public void setAssignmentArea(String assignmentArea) { this.assignmentArea = assignmentArea; }
    public List<String> getDependencies() { return dependencies; }
    public void setDependencies(List<String> dependencies) { this.dependencies = dependencies; }
    public Instant getDueDate() { return dueDate; }
    public void setDueDate(Instant dueDate) { this.dueDate = dueDate; }
    public List<String> getVerificationCriteria() { return verificationCriteria; }
    public void setVerificationCriteria(List<String> verificationCriteria) { this.verificationCriteria = verificationCriteria; }
    public int getEstimatedHours() { return estimatedHours; }
    public void setEstimatedHours(int estimatedHours) { this.estimatedHours = estimatedHours; }
    public int getActualHours() { return actualHours; }
    public void setActualHours(int actualHours) { this.actualHours = actualHours; }
    public String getJiraIssueId() { return jiraIssueId; }
    public void setJiraIssueId(String jiraIssueId) { this.jiraIssueId = jiraIssueId; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
}
