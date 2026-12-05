package com.smartdesk.ai.dto;

import com.smartdesk.ai.entity.AiAuditLog;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MetricsOverviewDto {
    private long totalRequests;
    private double successRate;
    private double fallbackRate;
    private double avgTtftMs;
    private double avgTotalLatencyMs;
    private long totalTokens;
    private long documentCount;
    private long chunkCount;
    private long openTicketCount;
    private boolean cloudCircuitOpen;
    private String activeLocalModel;
    private List<AiAuditLog> recentLogs;
}
