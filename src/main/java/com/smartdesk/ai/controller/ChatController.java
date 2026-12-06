package com.smartdesk.ai.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.agent.AgentOrchestrator;
import com.smartdesk.ai.common.ApiResponse;
import com.smartdesk.ai.common.TraceIdFilter;
import com.smartdesk.ai.dto.ChatRequest;
import com.smartdesk.ai.dto.ChatStreamEvent;
import com.smartdesk.ai.entity.ChatMessage;
import com.smartdesk.ai.entity.ChatSession;
import com.smartdesk.ai.security.AuthContext;
import com.smartdesk.ai.security.AuthUser;
import com.smartdesk.ai.service.ChatMemoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Slf4j
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
@Tag(name = "AI 对话与 Agent 编排接口")
public class ChatController {

    private final AgentOrchestrator orchestrator;
    private final ChatMemoryService memoryService;
    private final ObjectMapper objectMapper;

    // 使用虚拟线程执行器支撑高并发 SSE 流式输出（Java 21 特性）
    private final ExecutorService sseExecutor = Executors.newVirtualThreadPerTaskExecutor();

    @Operation(summary = "SSE 流式对话（支持 RAG 溯源、Agent 工具调用与多模型降级）")
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamChat(@Valid @RequestBody ChatRequest request) {
        SseEmitter emitter = new SseEmitter(180_000L);
        String traceId = MDC.get(TraceIdFilter.TRACE_ID_KEY);
        AuthUser currentUser = AuthContext.get();

        sseExecutor.submit(() -> {
            if (traceId != null) {
                MDC.put(TraceIdFilter.TRACE_ID_KEY, traceId);
            }
            AuthContext.set(currentUser);
            try {
                orchestrator.handleStreamChat(request, event -> sendEvent(emitter, event));
                emitter.complete();
            } catch (Exception ex) {
                log.error("SSE 流式对话异常", ex);
                sendEvent(emitter, ChatStreamEvent.builder()
                        .type("error")
                        .content(ex.getMessage() == null ? "服务调用失败" : ex.getMessage())
                        .traceId(traceId)
                        .build());
                emitter.complete();
            } finally {
                AuthContext.clear();
                MDC.remove(TraceIdFilter.TRACE_ID_KEY);
            }
        });
        return emitter;
    }

    @Operation(summary = "查询用户历史会话列表")
    @GetMapping("/sessions")
    public ApiResponse<List<ChatSession>> listSessions(@RequestParam(required = false) String userId) {
        String effectiveUser = !"demo-user".equals(AuthContext.username())
                ? AuthContext.username()
                : (userId == null || userId.isBlank() ? "demo-user" : userId);
        return ApiResponse.ok(memoryService.listSessions(effectiveUser));
    }

    @Operation(summary = "查询指定会话的完整消息记录")
    @GetMapping("/sessions/{sessionId}/messages")
    public ApiResponse<List<ChatMessage>> getSessionMessages(@PathVariable String sessionId) {
        return ApiResponse.ok(memoryService.getSessionMessages(sessionId));
    }

    private void sendEvent(SseEmitter emitter, ChatStreamEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            emitter.send(SseEmitter.event().name(event.getType()).data(json));
        } catch (IOException e) {
            log.debug("客户端已断开 SSE 连接: {}", e.getMessage());
        }
    }
}
