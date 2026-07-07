package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class RcaReport {
    private String id;
    private String concernId;
    private String rootCauseCategory; // Process | System | Data | Human | External | Unknown
    private String rootCauseSummary;
    private List<CausalChainEntry> causalChain;
    private List<String> contributingFactors;
    private List<String> evidenceReferenced;
    private boolean systemicIssueDetected;
    private List<String> affectedConcernsIfSystemic;
    private double confidenceScore;
    private String recommendedImpactScope; // NARROW | MODERATE | BROAD | ENTERPRISE
    private String estimatedRemediationComplexity; // LOW | MEDIUM | HIGH | CRITICAL
    private Instant completedAt;

    public RcaReport() {
        this.id = UUID.randomUUID().toString();
        this.completedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getConcernId() { return concernId; }
    public void setConcernId(String concernId) { this.concernId = concernId; }
    public String getRootCauseCategory() { return rootCauseCategory; }
    public void setRootCauseCategory(String rootCauseCategory) { this.rootCauseCategory = rootCauseCategory; }
    public String getRootCauseSummary() { return rootCauseSummary; }
    public void setRootCauseSummary(String rootCauseSummary) { this.rootCauseSummary = rootCauseSummary; }
    public List<CausalChainEntry> getCausalChain() { return causalChain; }
    public void setCausalChain(List<CausalChainEntry> causalChain) { this.causalChain = causalChain; }
    public List<String> getContributingFactors() { return contributingFactors; }
    public void setContributingFactors(List<String> contributingFactors) { this.contributingFactors = contributingFactors; }
    public List<String> getEvidenceReferenced() { return evidenceReferenced; }
    public void setEvidenceReferenced(List<String> evidenceReferenced) { this.evidenceReferenced = evidenceReferenced; }
    public boolean isSystemicIssueDetected() { return systemicIssueDetected; }
    public void setSystemicIssueDetected(boolean systemicIssueDetected) { this.systemicIssueDetected = systemicIssueDetected; }
    public List<String> getAffectedConcernsIfSystemic() { return affectedConcernsIfSystemic; }
    public void setAffectedConcernsIfSystemic(List<String> affectedConcernsIfSystemic) { this.affectedConcernsIfSystemic = affectedConcernsIfSystemic; }
    public double getConfidenceScore() { return confidenceScore; }
    public void setConfidenceScore(double confidenceScore) { this.confidenceScore = confidenceScore; }
    public String getRecommendedImpactScope() { return recommendedImpactScope; }
    public void setRecommendedImpactScope(String recommendedImpactScope) { this.recommendedImpactScope = recommendedImpactScope; }
    public String getEstimatedRemediationComplexity() { return estimatedRemediationComplexity; }
    public void setEstimatedRemediationComplexity(String estimatedRemediationComplexity) { this.estimatedRemediationComplexity = estimatedRemediationComplexity; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
}
