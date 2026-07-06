package com.example.sampleagent.service;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.Model;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.TextDelta;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.function.Consumer;

@Service
public class AgentService {

    private final AnthropicClient client;

    public AgentService(@Value("${anthropic.api.key}") String apiKey) {
        this.client = AnthropicOkHttpClient.builder()
                .apiKey(apiKey)
                .build();
    }

    // Phase 1: blocking call — waits for full response
    public String process(String input) {
        Message response = client.messages().create(
                MessageCreateParams.builder()
                        .model(Model.of("claude-opus-4-8"))
                        .maxTokens(1024L)
                        .addUserMessage(input)
                        .build()
        );

        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(textBlock -> textBlock.text())
                .findFirst()
                .orElse("(no response)");
    }

    // Phase 2: streaming call — pushes each text chunk to the consumer as it arrives
    public void streamProcess(String input, Consumer<String> onToken) {
        try (StreamResponse<RawMessageStreamEvent> response = client.messages().createStreaming(
                MessageCreateParams.builder()
                        .model(Model.of("claude-opus-4-8"))
                        .maxTokens(1024L)
                        .addUserMessage(input)
                        .build()
        )) {
            response.stream()
                    .flatMap(event -> event.contentBlockDelta().stream())
                    .map(delta -> delta.delta())
                    .flatMap(delta -> delta.text().stream())
                    .map(TextDelta::text)
                    .forEach(onToken);
        }
    }
}
