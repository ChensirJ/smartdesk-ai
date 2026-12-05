package com.smartdesk.ai.llm;

import com.smartdesk.ai.common.DesensitizeUtil;
import com.smartdesk.ai.common.TraceIdFilter;
import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.entity.AiAuditLog;
import com.smartdesk.ai.mapper.AiAuditLogMapper;
import com.smartdesk.ai.service.RateLimitService;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 企业级多模型 AI 网关核心服务：
 * 1. 智能路由（云端优先 / 本地隐私路由 / 手动指定）
 * 2. 熔断与自动降级（云端连续失败达到阈值 -> 熔断 -> 自动切换本地 Ollama qwen3.5:4b）
 * 3. 前置敏感词检测与数据脱敏
 * 4. 全链路 TraceId、TTFT 首字延迟、Token 消耗审计入库
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmGatewayService {

    private final OllamaLlmProvider ollamaProvider;
    private final OpenAiLlmProvider cloudProvider;
    private final AiProperties aiProperties;
    private final RateLimitService rateLimitService;
    private final AiAuditLogMapper auditLogMapper;

    private final AtomicInteger cloudFailureCount = new AtomicInteger(0);
    private final AtomicLong cloudCircuitOpenUntil = new AtomicLong(0);

    @Data
    @Builder
    public static class GatewayResult {
        private LlmResponse response;
        private String routeReason;
        private boolean fallbackUsed;
        private long ttftMs;
        private long totalLatencyMs;
    }

    public boolean isCloudCircuitOpen() {
        return System.currentTimeMillis() < cloudCircuitOpenUntil.get();
    }

    /**
     * 同步调用（用于 Agent Function Calling 工具决策阶段）
     */
    public GatewayResult chatWithTools(String userId, String sessionId, String routePreference,
                                       List<LlmMessage> messages, List<LlmToolDefinition> tools) {
        RouteDecision decision = decideRoute(routePreference, messages);
        long start = System.currentTimeMillis();
        boolean fallbackUsed = false;
        String routeReason = decision.reason;

        try {
            LlmResponse response = decision.provider.chat(messages, tools);
            if (decision.provider == cloudProvider) {
                resetCloudCircuit();
            }
            long totalMs = System.currentTimeMillis() - start;
            recordAudit(userId, sessionId, response, routeReason, false, totalMs, totalMs, true, null);
            rateLimitService.recordTokenUsage(userId, response.getPromptTokens() + response.getCompletionTokens());
            return GatewayResult.builder()
                    .response(response)
                    .routeReason(routeReason)
                    .fallbackUsed(false)
                    .ttftMs(totalMs)
                    .totalLatencyMs(totalMs)
                    .build();
        } catch (Exception ex) {
            if (decision.provider == cloudProvider) {
                recordCloudFailure(ex);
                log.warn("云端模型调用失败，触发降级切换至本地 Ollama ({}): {}", ollamaProvider.modelName(), ex.getMessage());
                fallbackUsed = true;
                routeReason = "CLOUD_ERROR_FALLBACK_LOCAL";
                LlmResponse fallbackResp = ollamaProvider.chat(messages, tools);
                long totalMs = System.currentTimeMillis() - start;
                recordAudit(userId, sessionId, fallbackResp, routeReason, true, totalMs, totalMs, true, ex.getMessage());
                rateLimitService.recordTokenUsage(userId, fallbackResp.getPromptTokens() + fallbackResp.getCompletionTokens());
                return GatewayResult.builder()
                        .response(fallbackResp)
                        .routeReason(routeReason)
                        .fallbackUsed(true)
                        .ttftMs(totalMs)
                        .totalLatencyMs(totalMs)
                        .build();
            }
            long totalMs = System.currentTimeMillis() - start;
            recordAudit(userId, sessionId, null, routeReason, fallbackUsed, totalMs, totalMs, false, ex.getMessage());
            throw new RuntimeException("本地 Ollama 调用失败，请检查 Ollama 服务是否已启动: " + ex.getMessage(), ex);
        }
    }

    /**
     * 流式调用（支持精确统计 TTFT 首字延迟与云端异常自动降级本地）
     */
    public GatewayResult streamChat(String userId, String sessionId, String routePreference,
                                    List<LlmMessage> messages, Consumer<String> onToken) {
        RouteDecision decision = decideRoute(routePreference, messages);
        long start = System.currentTimeMillis();
        AtomicLong firstTokenTime = new AtomicLong(-1);
        Consumer<String> timedConsumer = token -> {
            firstTokenTime.compareAndSet(-1, System.currentTimeMillis());
            onToken.accept(token);
        };

        try {
            LlmResponse response = decision.provider.streamChat(messages, timedConsumer);
            if (decision.provider == cloudProvider) {
                resetCloudCircuit();
            }
            long totalMs = System.currentTimeMillis() - start;
            long ttftMs = firstTokenTime.get() > 0 ? (firstTokenTime.get() - start) : totalMs;
            recordAudit(userId, sessionId, response, decision.reason, false, ttftMs, totalMs, true, null);
            rateLimitService.recordTokenUsage(userId, response.getPromptTokens() + response.getCompletionTokens());
            return GatewayResult.builder()
                    .response(response)
                    .routeReason(decision.reason)
                    .fallbackUsed(false)
                    .ttftMs(ttftMs)
                    .totalLatencyMs(totalMs)
                    .build();
        } catch (Exception ex) {
            if (decision.provider == cloudProvider) {
                recordCloudFailure(ex);
                log.warn("云端流式调用失败，自动降级至本地 Ollama ({}): {}", ollamaProvider.modelName(), ex.getMessage());
                String reason = "CLOUD_STREAM_FALLBACK_LOCAL";
                LlmResponse fallbackResp = ollamaProvider.streamChat(messages, timedConsumer);
                long totalMs = System.currentTimeMillis() - start;
                long ttftMs = firstTokenTime.get() > 0 ? (firstTokenTime.get() - start) : totalMs;
                recordAudit(userId, sessionId, fallbackResp, reason, true, ttftMs, totalMs, true, ex.getMessage());
                rateLimitService.recordTokenUsage(userId, fallbackResp.getPromptTokens() + fallbackResp.getCompletionTokens());
                return GatewayResult.builder()
                        .response(fallbackResp)
                        .routeReason(reason)
                        .fallbackUsed(true)
                        .ttftMs(ttftMs)
                        .totalLatencyMs(totalMs)
                        .build();
            }
            long totalMs = System.currentTimeMillis() - start;
            recordAudit(userId, sessionId, null, decision.reason, false, totalMs, totalMs, false, ex.getMessage());
            throw new RuntimeException("模型流式输出失败: " + ex.getMessage(), ex);
        }
    }

    private RouteDecision decideRoute(String preference, List<LlmMessage> messages) {
        String latestUserMsg = messages.stream()
                .filter(m -> "user".equals(m.getRole()))
                .reduce((first, second) -> second)
                .map(LlmMessage::getContent)
                .orElse("");

        // 1. 隐私合规保护：包含敏感词强制路由本地 Ollama，数据不出内网
        if (DesensitizeUtil.containsSensitiveKeywords(latestUserMsg)) {
            return new RouteDecision(ollamaProvider, "LOCAL_PRIVACY_GUARD");
        }
        // 2. 用户显式指定本地
        if ("LOCAL".equalsIgnoreCase(preference)) {
            return new RouteDecision(ollamaProvider, "USER_SELECTED_LOCAL");
        }
        // 3. 尝试云端路由（需已开启且未熔断）
        boolean preferCloud = "CLOUD".equalsIgnoreCase(preference)
                || "cloud".equalsIgnoreCase(aiProperties.getDefaultRoute());
        if (preferCloud) {
            if (!cloudProvider.isAvailable()) {
                return new RouteDecision(ollamaProvider, "CLOUD_UNCONFIGURED_USE_LOCAL");
            }
            if (isCloudCircuitOpen()) {
                return new RouteDecision(ollamaProvider, "CLOUD_CIRCUIT_OPEN_FALLBACK_LOCAL");
            }
            return new RouteDecision(cloudProvider, "CLOUD_PRIMARY");
        }
        return new RouteDecision(ollamaProvider, "LOCAL_DEFAULT_QWEN35_4B");
    }

    private void recordCloudFailure(Exception ex) {
        int count = cloudFailureCount.incrementAndGet();
        if (count >= aiProperties.getCircuitBreaker().getFailureThreshold()) {
            long openUntil = System.currentTimeMillis() + aiProperties.getCircuitBreaker().getOpenSeconds() * 1000L;
            cloudCircuitOpenUntil.set(openUntil);
            log.error("云端模型连续失败 {} 次，触发熔断器打开 {} 秒，最后错误: {}",
                    count, aiProperties.getCircuitBreaker().getOpenSeconds(), ex.getMessage());
        }
    }

    private void resetCloudCircuit() {
        cloudFailureCount.set(0);
        cloudCircuitOpenUntil.set(0);
    }

    private void recordAudit(String userId, String sessionId, LlmResponse resp, String routeReason,
                             boolean fallbackUsed, long ttftMs, long totalMs, boolean success, String errorMsg) {
        try {
            auditLogMapper.insert(AiAuditLog.builder()
                    .traceId(MDC.get(TraceIdFilter.TRACE_ID_KEY) == null ? "NONE" : MDC.get(TraceIdFilter.TRACE_ID_KEY))
                    .sessionId(sessionId)
                    .userId(userId == null ? "demo-user" : userId)
                    .provider(resp != null ? resp.getProvider() : "unknown")
                    .modelName(resp != null ? resp.getModel() : ollamaProvider.modelName())
                    .routeReason(routeReason)
                    .fallbackUsed(fallbackUsed)
                    .promptTokens(resp != null ? resp.getPromptTokens() : 0)
                    .completionTokens(resp != null ? resp.getCompletionTokens() : 0)
                    .ttftMs(ttftMs)
                    .totalLatencyMs(totalMs)
                    .success(success)
                    .errorMessage(errorMsg != null && errorMsg.length() > 480 ? errorMsg.substring(0, 480) : errorMsg)
                    .build());
        } catch (Exception e) {
            log.warn("写入 AI 审计日志失败: {}", e.getMessage());
        }
    }

    private record RouteDecision(LlmProvider provider, String reason) {
    }
}
