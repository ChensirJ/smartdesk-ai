package com.smartdesk.ai.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * SSE 流式响应统一事件结构
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatStreamEvent {
    /**
     * meta | tool_call | citation | token | done | error
     */
    private String type;
    private String content;
    private String sessionId;
    private String traceId;
    private String provider;
    private String model;
    private String routeReason;
    private Boolean fallbackUsed;
    private Boolean cacheHit;
    private String rewrittenQuery;
    private Long ttftMs;
    private Long totalLatencyMs;
    private List<CitationDto> citations;
    private Map<String, Object> toolEvent;
}
