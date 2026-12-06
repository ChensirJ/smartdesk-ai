package com.smartdesk.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "smartdesk.ai")
public class AiProperties {

    /**
     * local | cloud
     */
    private String defaultRoute = "local";
    private OllamaConfig ollama = new OllamaConfig();
    private CloudConfig cloud = new CloudConfig();
    private CircuitBreakerConfig circuitBreaker = new CircuitBreakerConfig();
    private RateLimitConfig rateLimit = new RateLimitConfig();
    private RagConfig rag = new RagConfig();
    private AuthConfig auth = new AuthConfig();
    private CacheConfig cache = new CacheConfig();

    @Data
    public static class OllamaConfig {
        private String baseUrl = "http://localhost:11434";
        private String chatModel = "qwen3.5:4b";
        private String embeddingModel = "qwen3.5:4b";
        private int timeoutSeconds = 120;
    }

    @Data
    public static class CloudConfig {
        private boolean enabled = false;
        private String baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1";
        private String apiKey = "";
        private String chatModel = "qwen-plus";
        private int timeoutSeconds = 30;
    }

    @Data
    public static class CircuitBreakerConfig {
        private int failureThreshold = 3;
        private int openSeconds = 60;
    }

    @Data
    public static class RateLimitConfig {
        private int qpsPerUser = 5;
        private int dailyTokenLimit = 100000;
    }

    @Data
    public static class RagConfig {
        private String qdrantUrl = "http://localhost:6333";
        private String collectionName = "smartdesk_knowledge";
        private String storageDir = "./data/uploads";
        private int chunkSize = 420;
        private int chunkOverlap = 80;
        private int topK = 4;
        private double minScore = 0.25;
    }

    @Data
    public static class AuthConfig {
        private String jwtSecret = "SmartDeskAI-2026-SecretKey-ChangeInProd-32BytesMin";
        private int expireHours = 24;
        private boolean strict = false;
    }

    @Data
    public static class CacheConfig {
        private boolean enabled = true;
        private int ttlMinutes = 30;
    }
}
