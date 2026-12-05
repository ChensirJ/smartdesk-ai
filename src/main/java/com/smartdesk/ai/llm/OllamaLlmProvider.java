package com.smartdesk.ai.llm;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 本地 Ollama 大模型适配器（针对 Mac M5 + qwen3.5:4b 深度优化）
 * 支持：同步对话、Function Calling 工具调用、NDJSON 真流式输出、本地文本向量化
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OllamaLlmProvider implements LlmProvider {

    private final WebClient webClient;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    @Override
    public String providerName() {
        return "ollama";
    }

    @Override
    public String modelName() {
        return aiProperties.getOllama().getChatModel();
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public LlmResponse chat(List<LlmMessage> messages, List<LlmToolDefinition> tools) {
        Map<String, Object> body = buildChatPayload(messages, tools, false);
        String raw = webClient.post()
                .uri(aiProperties.getOllama().getBaseUrl() + "/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(aiProperties.getOllama().getTimeoutSeconds()))
                .block();

        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode msgNode = root.path("message");
            String content = msgNode.path("content").asText("");
            List<LlmMessage.ToolCall> toolCalls = parseToolCalls(msgNode.path("tool_calls"));
            int promptTokens = root.path("prompt_eval_count").asInt(estimateTokens(messages));
            int completionTokens = root.path("eval_count").asInt(Math.max(1, content.length() / 2));

            return LlmResponse.builder()
                    .content(content)
                    .toolCalls(toolCalls)
                    .provider(providerName())
                    .model(modelName())
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .build();
        } catch (Exception e) {
            throw new RuntimeException("解析 Ollama 响应失败: " + e.getMessage(), e);
        }
    }

    @Override
    public LlmResponse streamChat(List<LlmMessage> messages, Consumer<String> onToken) {
        Map<String, Object> body = buildChatPayload(messages, null, true);
        StringBuilder fullContent = new StringBuilder();
        AtomicInteger promptTokens = new AtomicInteger(estimateTokens(messages));
        AtomicInteger completionTokens = new AtomicInteger(0);

        webClient.post()
                .uri(aiProperties.getOllama().getBaseUrl() + "/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToFlux(String.class)
                .timeout(Duration.ofSeconds(aiProperties.getOllama().getTimeoutSeconds()))
                .doOnNext(chunk -> {
                    for (String line : chunk.split("\n")) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty()) {
                            continue;
                        }
                        try {
                            JsonNode node = objectMapper.readTree(trimmed);
                            String token = node.path("message").path("content").asText("");
                            if (!token.isEmpty()) {
                                fullContent.append(token);
                                onToken.accept(token);
                            }
                            if (node.path("done").asBoolean(false)) {
                                if (node.has("prompt_eval_count")) {
                                    promptTokens.set(node.path("prompt_eval_count").asInt());
                                }
                                if (node.has("eval_count")) {
                                    completionTokens.set(node.path("eval_count").asInt());
                                }
                            }
                        } catch (Exception ex) {
                            log.debug("忽略 Ollama 非完整流分片: {}", trimmed);
                        }
                    }
                })
                .blockLast();

        int finalCompletion = completionTokens.get() > 0
                ? completionTokens.get()
                : Math.max(1, fullContent.length() / 2);

        return LlmResponse.builder()
                .content(fullContent.toString())
                .provider(providerName())
                .model(modelName())
                .promptTokens(promptTokens.get())
                .completionTokens(finalCompletion)
                .build();
    }

    /**
     * 调用本地 Ollama 生成文本向量（优先 /api/embed，兼容旧版 /api/embeddings）
     */
    public List<Double> embed(String text) {
        String model = aiProperties.getOllama().getEmbeddingModel();
        try {
            Map<String, Object> payload = Map.of("model", model, "input", text);
            String raw = webClient.post()
                    .uri(aiProperties.getOllama().getBaseUrl() + "/api/embed")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(60))
                    .block();
            JsonNode root = objectMapper.readTree(raw);
            JsonNode embeddings = root.path("embeddings");
            if (embeddings.isArray() && !embeddings.isEmpty()) {
                return toDoubleList(embeddings.get(0));
            }
        } catch (Exception e) {
            log.warn("Ollama /api/embed 调用失败，尝试兼容接口 /api/embeddings: {}", e.getMessage());
        }

        // 兼容旧版 Ollama /api/embeddings
        Map<String, Object> legacyPayload = Map.of("model", model, "prompt", text);
        String raw = webClient.post()
                .uri(aiProperties.getOllama().getBaseUrl() + "/api/embeddings")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(legacyPayload)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(Duration.ofSeconds(60))
                .block();
        try {
            JsonNode root = objectMapper.readTree(raw);
            return toDoubleList(root.path("embedding"));
        } catch (Exception e) {
            throw new RuntimeException("Ollama 向量生成失败，请确认 Ollama 已启动且存在模型 " + model, e);
        }
    }

    private Map<String, Object> buildChatPayload(List<LlmMessage> messages, List<LlmToolDefinition> tools, boolean stream) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", aiProperties.getOllama().getChatModel());
        body.put("stream", stream);
        // 关闭 Qwen3/3.5 默认长思考以提升 4B 本地响应速度与首字延迟（TTFT）
        body.put("think", false);
        body.put("options", Map.of("temperature", 0.3, "num_ctx", 4096));

        List<Map<String, Object>> msgList = new ArrayList<>();
        for (LlmMessage m : messages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("role", m.getRole());
            item.put("content", m.getContent() == null ? "" : m.getContent());
            if (m.getToolCalls() != null && !m.getToolCalls().isEmpty()) {
                List<Map<String, Object>> tcList = new ArrayList<>();
                for (LlmMessage.ToolCall tc : m.getToolCalls()) {
                    tcList.add(Map.of(
                            "function", Map.of(
                                    "name", tc.getName(),
                                    "arguments", tc.getArguments() == null ? Map.of() : tc.getArguments()
                            )
                    ));
                }
                item.put("tool_calls", tcList);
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

    private List<LlmMessage.ToolCall> parseToolCalls(JsonNode toolCallsNode) {
        if (toolCallsNode == null || !toolCallsNode.isArray() || toolCallsNode.isEmpty()) {
            return Collections.emptyList();
        }
        List<LlmMessage.ToolCall> result = new ArrayList<>();
        int idx = 0;
        for (JsonNode tc : toolCallsNode) {
            JsonNode fn = tc.path("function");
            String name = fn.path("name").asText("");
            Map<String, Object> args = new HashMap<>();
            JsonNode argsNode = fn.path("arguments");
            if (argsNode.isObject()) {
                args = objectMapper.convertValue(argsNode, new TypeReference<>() {});
            } else if (argsNode.isTextual()) {
                try {
                    args = objectMapper.readValue(argsNode.asText(), new TypeReference<>() {});
                } catch (Exception ignored) {
                }
            }
            if (!name.isBlank()) {
                result.add(LlmMessage.ToolCall.builder()
                        .id("call_" + (++idx))
                        .name(name)
                        .arguments(args)
                        .build());
            }
        }
        return result;
    }

    private List<Double> toDoubleList(JsonNode arrayNode) {
        List<Double> vector = new ArrayList<>(arrayNode.size());
        for (JsonNode n : arrayNode) {
            vector.add(n.asDouble());
        }
        return vector;
    }

    private int estimateTokens(List<LlmMessage> messages) {
        int chars = messages.stream()
                .mapToInt(m -> m.getContent() == null ? 0 : m.getContent().length())
                .sum();
        return Math.max(1, chars / 2);
    }
}
