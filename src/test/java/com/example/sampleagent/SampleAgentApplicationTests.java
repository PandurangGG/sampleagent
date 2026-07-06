package com.example.sampleagent;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@TestPropertySource(properties = "anthropic.api.key=test-key-not-used-at-boot")
class SampleAgentApplicationTests {

    @Test
    void contextLoads() {
    }
}
