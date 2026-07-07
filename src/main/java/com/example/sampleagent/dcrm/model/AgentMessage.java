package com.example.sampleagent.dcrm.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public class AgentMessage {
    private String messageId;
    private Instant timestamp;
    private String fromAgent;
    private String toAgent;
    private MessageType messageType;
    private String dataConcernId;
    private Map<String, Object> payload;
    private String priority; // LOW | NORMAL | HIGH | CRITICAL
    private int retryCount;
    private String parentMessageId;
    private boolean processed;
    private Instant processedAt;

    public AgentMessage() {
        this.messageId = UUID.randomUUID().toString();
        this.timestamp = Instant.now();
        this.priority = "NORMAL";
        this.retryCount = 0;
        this.processed = false;
    }

    public AgentMessage(String fromAgent, String toAgent, MessageType messageType,
                        String dataConcernId, Map<String, Object> payload) {
        this();
        this.fromAgent = fromAgent;
        this.toAgent = toAgent;
        this.messageType = messageType;
        this.dataConcernId = dataConcernId;
        this.payload = payload;
    }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }
    public Instant getTimestamp() { return timestamp; }
    public void setTimestamp(Instant timestamp) { this.timestamp = timestamp; }
    public String getFromAgent() { return fromAgent; }
    public void setFromAgent(String fromAgent) { this.fromAgent = fromAgent; }
    public String getToAgent() { return toAgent; }
    public void setToAgent(String toAgent) { this.toAgent = toAgent; }
    public MessageType getMessageType() { return messageType; }
    public void setMessageType(MessageType messageType) { this.messageType = messageType; }
    public String getDataConcernId() { return dataConcernId; }
    public void setDataConcernId(String dataConcernId) { this.dataConcernId = dataConcernId; }
    public Map<String, Object> getPayload() { return payload; }
    public void setPayload(Map<String, Object> payload) { this.payload = payload; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public int getRetryCount() { return retryCount; }
    public void setRetryCount(int retryCount) { this.retryCount = retryCount; }
    public String getParentMessageId() { return parentMessageId; }
    public void setParentMessageId(String parentMessageId) { this.parentMessageId = parentMessageId; }
    public boolean isProcessed() { return processed; }
    public void setProcessed(boolean processed) { this.processed = processed; }
    public Instant getProcessedAt() { return processedAt; }
    public void setProcessedAt(Instant processedAt) { this.processedAt = processedAt; }
}
