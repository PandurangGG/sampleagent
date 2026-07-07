package com.example.sampleagent.dcrm.service;

import com.example.sampleagent.dcrm.model.AgentMessage;
import com.example.sampleagent.dcrm.model.MessageType;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.stream.Collectors;

@Service
public class AgentMessageBus {

    private static final int MAX_HISTORY = 500;

    // Per-agent inbox queues
    private final Map<String, LinkedBlockingDeque<AgentMessage>> inboxes = new ConcurrentHashMap<>();

    // Full chronological log for audit/dashboard
    private final CopyOnWriteArrayList<AgentMessage> history = new CopyOnWriteArrayList<>();

    public void publish(AgentMessage message) {
        String target = message.getToAgent();
        inboxes.computeIfAbsent(target, k -> new LinkedBlockingDeque<>(1000))
               .offer(message);
        if (history.size() >= MAX_HISTORY) {
            history.remove(0);
        }
        history.add(message);
    }

    public AgentMessage publish(String fromAgent, String toAgent, MessageType type,
                                 String concernId, Map<String, Object> payload) {
        AgentMessage msg = new AgentMessage(fromAgent, toAgent, type, concernId, payload);
        publish(msg);
        return msg;
    }

    public Optional<AgentMessage> poll(String agentId) {
        LinkedBlockingDeque<AgentMessage> inbox = inboxes.get(agentId);
        if (inbox == null) return Optional.empty();
        return Optional.ofNullable(inbox.poll());
    }

    public List<AgentMessage> drainInbox(String agentId) {
        LinkedBlockingDeque<AgentMessage> inbox = inboxes.get(agentId);
        if (inbox == null) return Collections.emptyList();
        List<AgentMessage> drained = new ArrayList<>();
        inbox.drainTo(drained);
        return drained;
    }

    public void markProcessed(AgentMessage message) {
        message.setProcessed(true);
        message.setProcessedAt(Instant.now());
    }

    public List<AgentMessage> getHistory(int limit) {
        List<AgentMessage> all = new ArrayList<>(history);
        Collections.reverse(all);
        return all.stream().limit(limit).collect(Collectors.toList());
    }

    public List<AgentMessage> getHistoryForConcern(String concernId) {
        return history.stream()
                .filter(m -> concernId.equals(m.getDataConcernId()))
                .collect(Collectors.toList());
    }

    public int getQueueDepth(String agentId) {
        LinkedBlockingDeque<AgentMessage> inbox = inboxes.get(agentId);
        return inbox == null ? 0 : inbox.size();
    }
}
