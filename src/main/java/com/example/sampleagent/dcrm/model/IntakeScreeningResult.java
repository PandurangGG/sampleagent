package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class IntakeScreeningResult {
    private String id;
    private String concernId;
    private String screeningResult;    // PASS | RETURN
    private SubPhase assignedSubPhase;
    private String classifiedL0Domain;
    private String classifiedL1Domain;
    private String assignmentArea;
    private List<String> duplicateIds;
    private List<String> missingFields;
    private Priority priority;
    private Instant slaDueDate;
    private String screeningNotes;
    private double confidenceScore;
    private Instant completedAt;

    public IntakeScreeningResult() {
        this.id = UUID.randomUUID().toString();
        this.completedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getConcernId() { return concernId; }
    public void setConcernId(String concernId) { this.concernId = concernId; }
    public String getScreeningResult() { return screeningResult; }
    public void setScreeningResult(String screeningResult) { this.screeningResult = screeningResult; }
    public SubPhase getAssignedSubPhase() { return assignedSubPhase; }
    public void setAssignedSubPhase(SubPhase assignedSubPhase) { this.assignedSubPhase = assignedSubPhase; }
    public String getClassifiedL0Domain() { return classifiedL0Domain; }
    public void setClassifiedL0Domain(String classifiedL0Domain) { this.classifiedL0Domain = classifiedL0Domain; }
    public String getClassifiedL1Domain() { return classifiedL1Domain; }
    public void setClassifiedL1Domain(String classifiedL1Domain) { this.classifiedL1Domain = classifiedL1Domain; }
    public String getAssignmentArea() { return assignmentArea; }
    public void setAssignmentArea(String assignmentArea) { this.assignmentArea = assignmentArea; }
    public List<String> getDuplicateIds() { return duplicateIds; }
    public void setDuplicateIds(List<String> duplicateIds) { this.duplicateIds = duplicateIds; }
    public List<String> getMissingFields() { return missingFields; }
    public void setMissingFields(List<String> missingFields) { this.missingFields = missingFields; }
    public Priority getPriority() { return priority; }
    public void setPriority(Priority priority) { this.priority = priority; }
    public Instant getSlaDueDate() { return slaDueDate; }
    public void setSlaDueDate(Instant slaDueDate) { this.slaDueDate = slaDueDate; }
    public String getScreeningNotes() { return screeningNotes; }
    public void setScreeningNotes(String screeningNotes) { this.screeningNotes = screeningNotes; }
    public double getConfidenceScore() { return confidenceScore; }
    public void setConfidenceScore(double confidenceScore) { this.confidenceScore = confidenceScore; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
}
