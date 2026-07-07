package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.UUID;

public class PhaseTransition {
    private String id;
    private String concernId;
    private Phase fromPhase;
    private Phase toPhase;
    private SubPhase fromSubPhase;
    private SubPhase toSubPhase;
    private String triggeredBy;
    private String transitionType; // AUTO | MANUAL | ESCALATION
    private String notes;
    private Instant occurredAt;

    public PhaseTransition() {
        this.id = UUID.randomUUID().toString();
        this.occurredAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getConcernId() { return concernId; }
    public void setConcernId(String concernId) { this.concernId = concernId; }
    public Phase getFromPhase() { return fromPhase; }
    public void setFromPhase(Phase fromPhase) { this.fromPhase = fromPhase; }
    public Phase getToPhase() { return toPhase; }
    public void setToPhase(Phase toPhase) { this.toPhase = toPhase; }
    public SubPhase getFromSubPhase() { return fromSubPhase; }
    public void setFromSubPhase(SubPhase fromSubPhase) { this.fromSubPhase = fromSubPhase; }
    public SubPhase getToSubPhase() { return toSubPhase; }
    public void setToSubPhase(SubPhase toSubPhase) { this.toSubPhase = toSubPhase; }
    public String getTriggeredBy() { return triggeredBy; }
    public void setTriggeredBy(String triggeredBy) { this.triggeredBy = triggeredBy; }
    public String getTransitionType() { return transitionType; }
    public void setTransitionType(String transitionType) { this.transitionType = transitionType; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
}
