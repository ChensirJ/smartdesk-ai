package com.smartdesk.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.agent.AgentOrchestrator;
import com.smartdesk.ai.agent.AgentTool;
import com.smartdesk.ai.agent.AgentToolRegistry;
import com.smartdesk.ai.dto.ChatRequest;
import com.smartdesk.ai.dto.ChatStreamEvent;
import com.smartdesk.ai.llm.LlmGatewayService;
import com.smartdesk.ai.llm.LlmMessage;
import com.smartdesk.ai.llm.LlmResponse;
import com.smartdesk.ai.llm.LlmToolDefinition;
import com.smartdesk.ai.rag.RagService;
import com.smartdesk.ai.service.ChatMemoryService;
import com.smartdesk.ai.service.RateLimitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AgentOrchestratorTest {

    @Mock
    private RateLimitService rateLimitService;
    @Mock
    private ChatMemoryService memoryService;
    @Mock
    private RagService ragService;
    @Mock
    private LlmGatewayService gatewayService;

    private AgentOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        AgentTool fakeCreateTicketTool = new AgentTool() {
            @Override
            public String name() {
                return "create_ticket";
            }

            @Override
            public LlmToolDefinition definition() {
                return LlmToolDefinition.builder()
                        .name("create_ticket")
                        .description("create ticket")
                        .parametersSchema(Map.of("type", "object"))
                        .build();
            }

            @Override
            public String execute(Map<String, Object> arguments, String userId) {
                return "工单创建成功：TK-20269999";
            }
        };

        AgentToolRegistry registry = new AgentToolRegistry(List.of(fakeCreateTicketTool));
        orchestrator = new AgentOrchestrator(
                rateLimitService, memoryService, ragService, registry, gatewayService, new ObjectMapper()
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldTriggerToolInMultiTurnSlotFillingEvenWithoutKeywordInLatestTurn() {
        when(memoryService.ensureSession(any(), anyString(), anyString(), anyString())).thenReturn("sess-1");
        // 上一轮对话提到了“工单”，本轮用户仅补充具体现象，未重复“工单”关键词
        when(memoryService.getRecentHistory("sess-1")).thenReturn(List.of(
                LlmMessage.user("帮我创建中优先级工单"),
                LlmMessage.assistant("请补充具体问题现象")
        ));
        when(ragService.hybridSearch(anyString(), anyInt())).thenReturn(List.of());

        LlmMessage.ToolCall call = LlmMessage.ToolCall.builder()
                .id("call_1")
                .name("create_ticket")
                .arguments(Map.of("title", "MacBook 无法开机", "description", "进水后无法开机"))
                .build();
        when(gatewayService.chatWithTools(anyString(), anyString(), anyString(), anyList(), anyList()))
                .thenReturn(LlmGatewayService.GatewayResult.builder()
                        .response(LlmResponse.builder().content("").toolCalls(List.of(call)).build())
                        .routeReason("LOCAL_DEFAULT_QWEN35_4B")
                        .build());

        when(gatewayService.streamChat(anyString(), anyString(), anyString(), anyList(), any(Consumer.class)))
                .thenAnswer(inv -> {
                    Consumer<String> onToken = inv.getArgument(4);
                    onToken.accept("已为您创建工单 TK-20269999");
                    return LlmGatewayService.GatewayResult.builder()
                            .response(LlmResponse.builder()
                                    .content("已为您创建工单 TK-20269999")
                                    .provider("ollama")
                                    .model("qwen3.5:4b")
                                    .build())
                            .routeReason("LOCAL_DEFAULT_QWEN35_4B")
                            .ttftMs(120)
                            .totalLatencyMs(350)
                            .build();
                });

        ChatRequest req = new ChatRequest();
        req.setSessionId("sess-1");
        req.setUserId("demo-user");
        req.setMode("AUTO");
        req.setMessage("MacBook Pro 进水无法开机，联系电话13812345678");

        List<ChatStreamEvent> events = new ArrayList<>();
        orchestrator.handleStreamChat(req, events::add);

        assertTrue(events.stream().anyMatch(e -> "tool_call".equals(e.getType())));
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.getType())));
        // 验证手机号已在落库前完成脱敏
        verify(memoryService).appendMessage(
                eq("sess-1"), eq("user"), contains("138****5678"),
                isNull(), isNull(), isNull(), any()
        );
    }
}
