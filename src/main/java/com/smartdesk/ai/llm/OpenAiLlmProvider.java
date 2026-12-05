package com.smartdesk.ai.llm;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;

/**
 * 云端 OpenAI 兼容协议大模型适配器（通义千问 / DeepSeek / OpenAI 通用）
 * 与 OllamaLlmProvider 组成云端主用 + 本地兜底的混合多模型网关
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpenAiLlmProvider implements LlmProvider {

    private final WebClient webClient;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    @Override
    public String providerName() {
        return "cloud-openai";
    }

    @Override
    public String modelName() {
        return aiProperties.getCloud().getChatModel();
    }

    @Override
    public boolean isAvailable() {
        AiProperties.CloudConfig cfg = aiProperties.getCloud();
        return cfg.isEnabled() && cfg.getApiKey() != null && !cfg.getApiKey().isBlank();
    }

    @Override
    public LlmResponse chat(List<LlmMessage> messages, List<LlmToolDefinition> tools) {
        Map<String, Object> body = buildPayload(messages, tools, false);
        String raw = webClient.post()
                .uri(aiProperties.getCloud().getBaseUrl() + "/chat/completions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + aiProperties.getCloud().getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(aiProperties.getCloud().getTimeoutSeconds()))
                .block();

        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode msg = root.path("choices").path(0).path("message");
            String content = msg.path("content").asText("");
            List<LlmMessage.ToolCall> toolCalls = parseToolCalls(msg.path("tool_calls"));
            int promptTokens = root.path("usage").path("prompt_tokens").asInt(100);
            int completionTokens = root.path("usage").path("completion_tokens").asInt(Math.max(1, content.length() / 2));

            return LlmResponse.builder()
                    .content(content)
                    .toolCalls(toolCalls)
                    .provider(providerName())
                    .model(modelName())
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .build();
        } catch (Exception e) {
            throw new RuntimeException("解析云端 LLM 响应失败: " + e.getMessage(), e);
        }
    }

    @Override
    public LlmResponse streamChat(List<LlmMessage> messages, Consumer<String> onToken) {
        Map<String, Object> body = buildPayload(messages, null, true);
        StringBuilder fullContent = new StringBuilder();

        webClient.post()
                .uri(aiProperties.getCloud().getBaseUrl() + "/chat/completions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + aiProperties.getCloud().getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToFlux(String.class)
                .timeout(Duration.ofSeconds(aiProperties.getCloud().getTimeoutSeconds()))
                .doOnNext(chunk -> {
                    for (String line : chunk.split("\n")) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || trimmed.equals("data: [DONE]") || trimmed.equals("[DONE]")) {
                            continue;
                        }
                        if (trimmed.startsWith("data:")) {
                            trimmed = trimmed.substring(5).trim();
                        }
                        try {
                            JsonNode node = objectMapper.readTree(trimmed);
                            String token = node.path("choices").path(0).path("delta").path("content").asText("");
                            if (!token.isEmpty()) {
                                fullContent.append(token);
                                onToken.accept(token);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                })
                .blockLast();

        int promptTokens = messages.stream().mapToInt(m -> m.getContent() == null ? 0 : m.getContent().length()).sum() / 2;
        return LlmResponse.builder()
                .content(fullContent.toString())
                .provider(providerName())
                .model(modelName())
                .promptTokens(Math.max(1, promptTokens))
                .completionTokens(Math.max(1, fullContent.length() / 2))
                .build();
    }

    private Map<String, Object> buildPayload(List<LlmMessage> messages, List<LlmToolDefinition> tools, boolean stream) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", aiProperties.getCloud().getChatModel());
        body.put("stream", stream);
        body.put("temperature", 0.3);

        List<Map<String, Object>> msgList = new ArrayList<>();
        for (LlmMessage m : messages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("role", m.getRole());
            item.put("content", m.getContent() == null ? "" : m.getContent());
            if ("tool".equals(m.getRole()) && m.getToolCallId() != null) {
                item.put("tool_call_id", m.getToolCallId());
            }
            msgList.add(item);
        }
        body.put("messages", msgList);

        if (tools != null && !tools.isEmpty()) {
            List<Map<String, Object>> toolList = new ArrayList<>();
            for (LlmToolDefinition t : tools) {
                toolList.add(Map.of(
                        "type", "function",
                        "function", Map.of(
                                "name", t.getName(),
                                "description", t.getDescription(),
                                "parameters", t.getParametersSchema()
                        )
                ));
            }
            body.put("tools", toolList);
        }
        return body;
    }

    private List<LlmMessage.ToolCall> parseToolCalls(JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            return Collections.emptyList();
        }
        List<LlmMessage.ToolCall> list = new ArrayList<>();
        for (JsonNode tc : node) {
            String id = tc.path("id").asText("call_1");
            JsonNode fn = tc.path("function");
            String name = fn.path("name").asText("");
            Map<String, Object> args = new HashMap<>();
            String rawArgs = fn.path("arguments").asText("{}");
            try {
                args = objectMapper.readValue(rawArgs, new TypeReference<>() {});
            } catch (Exception ignored) {
            }
            if (!name.isBlank()) {
                list.add(LlmMessage.ToolCall.builder().id(id).name(name).arguments(args).build());
            }
        }
        return list;
    }
}
