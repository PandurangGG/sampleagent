package com.example.sampleagent.controller;

import com.example.sampleagent.service.AgentService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentService agentService;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of("status", "UP", "service", "sampleagent"));
    }

    // Phase 1: blocking — returns full response when Claude finishes
    @PostMapping("/run")
    public ResponseEntity<Map<String, Object>> run(@RequestBody Map<String, String> request) {
        String input = request.getOrDefault("input", "");
        String result = agentService.process(input);
        return ResponseEntity.ok(Map.of("input", input, "output", result));
    }

    // Phase 2: streaming — pushes tokens to the client as Claude generates them
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String input) {
        SseEmitter emitter = new SseEmitter(60_000L);

        // Virtual thread (Java 21) so the blocking SDK stream doesn't tie up a Tomcat thread
        Thread.ofVirtual().start(() -> {
            try {
                agentService.streamProcess(input, chunk -> {
                    try {
                        emitter.send(SseEmitter.event().data(chunk));
                    } catch (IOException e) {
                        emitter.completeWithError(e);
                    }
                });
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }
}
