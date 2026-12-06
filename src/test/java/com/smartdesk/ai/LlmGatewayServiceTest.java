package com.smartdesk.ai;

import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.entity.AiAuditLog;
import com.smartdesk.ai.llm.*;
import com.smartdesk.ai.mapper.AiAuditLogMapper;
import com.smartdesk.ai.service.RateLimitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LlmGatewayServiceTest {

    @Mock
    private OllamaLlmProvider ollamaProvider;
    @Mock
    private OpenAiLlmProvider cloudProvider;
    @Mock
    private RateLimitService rateLimitService;
    @Mock
    private AiAuditLogMapper auditLogMapper;

    private AiProperties aiProperties;
    private LlmGatewayService gatewayService;

    @BeforeEach
    void setUp() {
        aiProperties = new AiProperties();
        aiProperties.setDefaultRoute("cloud");
        aiProperties.getCircuitBreaker().setFailureThreshold(2);
        aiProperties.getCircuitBreaker().setOpenSeconds(60);

        lenient().when(ollamaProvider.modelName()).thenReturn("qwen3.5:4b");
        lenient().when(ollamaProvider.providerName()).thenReturn("ollama");
        lenient().when(cloudProvider.isAvailable()).thenReturn(true);

        gatewayService = new LlmGatewayService(
                ollamaProvider, cloudProvider, aiProperties, rateLimitService, auditLogMapper
        );
    }

    @Test
    void shouldRouteSensitiveQueryDirectlyToLocalOllama() {
        LlmResponse localResp = LlmResponse.builder()
                .content("本地隐私回复")
                .provider("ollama")
                .model("qwen3.5:4b")
                .promptTokens(20)
                .completionTokens(15)
                .build();
        when(ollamaProvider.chat(anyList(), any())).thenReturn(localResp);

        LlmGatewayService.GatewayResult result = gatewayService.chatWithTools(
                "u1", "s1", "CLOUD",
                List.of(LlmMessage.user("帮我查询员工薪资明细")),
                List.of()
        );

        assertEquals("LOCAL_PRIVACY_GUARD", result.getRouteReason());
        assertFalse(result.isFallbackUsed());
        assertEquals("ollama", result.getResponse().getProvider());
        verify(cloudProvider, never()).chat(anyList(), any());
        verify(rateLimitService).recordTokenUsage("u1", 35);
    }

    @Test
    void shouldFallbackToLocalAndOpenCircuitAfterRepeatedCloudFailures() {
        when(cloudProvider.chat(anyList(), any())).thenThrow(new RuntimeException("upstream timeout"));
        LlmResponse localResp = LlmResponse.builder()
                .content("本地兜底回复")
                .provider("ollama")
                .model("qwen3.5:4b")
                .promptTokens(10)
                .completionTokens(10)
                .build();
        when(ollamaProvider.chat(anyList(), any())).thenReturn(localResp);

        // 第 1 次失败：降级本地，未达到阈值 2，熔断器仍闭合
        LlmGatewayService.GatewayResult r1 = gatewayService.chatWithTools(
                "u1", "s1", "CLOUD", List.of(LlmMessage.user("普通技术咨询")), List.of()
        );
        assertTrue(r1.isFallbackUsed());
        assertEquals("CLOUD_ERROR_FALLBACK_LOCAL", r1.getRouteReason());
        assertFalse(gatewayService.isCloudCircuitOpen());

        // 第 2 次失败：达到阈值 2，熔断器打开
        LlmGatewayService.GatewayResult r2 = gatewayService.chatWithTools(
                "u1", "s1", "CLOUD", List.of(LlmMessage.user("普通技术咨询")), List.of()
        );
        assertTrue(r2.isFallbackUsed());
        assertTrue(gatewayService.isCloudCircuitOpen());

        // 第 3 次请求：熔断器已开，不再调用云端，直接走本地
        LlmGatewayService.GatewayResult r3 = gatewayService.chatWithTools(
                "u1", "s1", "CLOUD", List.of(LlmMessage.user("普通技术咨询")), List.of()
        );
        assertEquals("CLOUD_CIRCUIT_OPEN_FALLBACK_LOCAL", r3.getRouteReason());
        verify(cloudProvider, times(2)).chat(anyList(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldStreamTokensAndTrackTtft() {
        when(cloudProvider.streamChat(anyList(), any(Consumer.class))).thenAnswer(inv -> {
            Consumer<String> onToken = inv.getArgument(1);
            onToken.accept("你");
            onToken.accept("好");
            return LlmResponse.builder()
                    .content("你好")
                    .provider("cloud-openai")
                    .model("qwen-plus")
                    .promptTokens(12)
                    .completionTokens(8)
                    .build();
        });

        StringBuilder collected = new StringBuilder();
        LlmGatewayService.GatewayResult res = gatewayService.streamChat(
                "u1", "s1", "CLOUD", List.of(LlmMessage.user("打个招呼")), collected::append
        );

        assertEquals("你好", collected.toString());
        assertEquals("CLOUD_PRIMARY", res.getRouteReason());
        assertFalse(res.isFallbackUsed());
        assertTrue(res.getTtftMs() >= 0);
        verify(auditLogMapper, times(1)).insert(any(AiAuditLog.class));
    }
}
