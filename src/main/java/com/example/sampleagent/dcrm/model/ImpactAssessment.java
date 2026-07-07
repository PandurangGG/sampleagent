package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class ImpactAssessment {
    private String id;
    private String concernId;
    private long recordCount;
    private int tableCount;
    private int systemCount;
    private double businessImpactScore;
    private List<String> downstreamSystemsAffected;
    private String regulatoryExposure; // NONE | LOW | MEDIUM | HIGH | CRITICAL
    private String financialExposureEstimate;
    private boolean historicalRemediationRequired;
    private double overallImpactScore;
    private String impactCategory; // LOW | MEDIUM | HIGH | CRITICAL
    private String remediationUrgency; // STANDARD | EXPEDITED | EMERGENCY
    private boolean requiresExecutiveNotification;
    private Instant completedAt;

    public ImpactAssessment() {
        this.id = UUID.randomUUID().toString();
        this.completedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getConcernId() { return concernId; }
    public void setConcernId(String concernId) { this.concernId = concernId; }
    public long getRecordCount() { return recordCount; }
    public void setRecordCount(long recordCount) { this.recordCount = recordCount; }
    public int getTableCount() { return tableCount; }
    public void setTableCount(int tableCount) { this.tableCount = tableCount; }
    public int getSystemCount() { return systemCount; }
    public void setSystemCount(int systemCount) { this.systemCount = systemCount; }
    public double getBusinessImpactScore() { return businessImpactScore; }
    public void setBusinessImpactScore(double businessImpactScore) { this.businessImpactScore = businessImpactScore; }
    public List<String> getDownstreamSystemsAffected() { return downstreamSystemsAffected; }
    public void setDownstreamSystemsAffected(List<String> downstreamSystemsAffected) { this.downstreamSystemsAffected = downstreamSystemsAffected; }
    public String getRegulatoryExposure() { return regulatoryExposure; }
    public void setRegulatoryExposure(String regulatoryExposure) { this.regulatoryExposure = regulatoryExposure; }
    public String getFinancialExposureEstimate() { return financialExposureEstimate; }
    public void setFinancialExposureEstimate(String financialExposureEstimate) { this.financialExposureEstimate = financialExposureEstimate; }
    public boolean isHistoricalRemediationRequired() { return historicalRemediationRequired; }
    public void setHistoricalRemediationRequired(boolean historicalRemediationRequired) { this.historicalRemediationRequired = historicalRemediationRequired; }
    public double getOverallImpactScore() { return overallImpactScore; }
    public void setOverallImpactScore(double overallImpactScore) { this.overallImpactScore = overallImpactScore; }
    public String getImpactCategory() { return impactCategory; }
    public void setImpactCategory(String impactCategory) { this.impactCategory = impactCategory; }
    public String getRemediationUrgency() { return remediationUrgency; }
    public void setRemediationUrgency(String remediationUrgency) { this.remediationUrgency = remediationUrgency; }
    public boolean isRequiresExecutiveNotification() { return requiresExecutiveNotification; }
    public void setRequiresExecutiveNotification(boolean requiresExecutiveNotification) { this.requiresExecutiveNotification = requiresExecutiveNotification; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
}
