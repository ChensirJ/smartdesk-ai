package com.smartdesk.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.dto.MetricsOverviewDto;
import com.smartdesk.ai.entity.AiAuditLog;
import com.smartdesk.ai.entity.ChatFeedback;
import com.smartdesk.ai.entity.SupportTicket;
import com.smartdesk.ai.llm.LlmGatewayService;
import com.smartdesk.ai.mapper.AiAuditLogMapper;
import com.smartdesk.ai.mapper.ChatFeedbackMapper;
import com.smartdesk.ai.mapper.DocumentChunkMapper;
import com.smartdesk.ai.mapper.KnowledgeDocumentMapper;
import com.smartdesk.ai.mapper.SupportTicketMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class MetricsService {

    private final AiAuditLogMapper auditLogMapper;
    private final ChatFeedbackMapper feedbackMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final SupportTicketMapper ticketMapper;
    private final LlmGatewayService gatewayService;
    private final AiProperties aiProperties;

    public MetricsOverviewDto getOverview() {
        List<AiAuditLog> allLogs = auditLogMapper.selectList(
                new LambdaQueryWrapper<AiAuditLog>().orderByDesc(AiAuditLog::getId).last("LIMIT 200")
        );

        long total = allLogs.size();
        long successCount = allLogs.stream().filter(l -> Boolean.TRUE.equals(l.getSuccess())).count();
        long fallbackCount = allLogs.stream().filter(l -> Boolean.TRUE.equals(l.getFallbackUsed())).count();
        long cacheHitCount = allLogs.stream().filter(l -> Boolean.TRUE.equals(l.getCacheHit())).count();
        double avgTtft = allLogs.stream().mapToLong(l -> l.getTtftMs() == null ? 0 : l.getTtftMs()).average().orElse(0);
        double avgTotal = allLogs.stream().mapToLong(l -> l.getTotalLatencyMs() == null ? 0 : l.getTotalLatencyMs()).average().orElse(0);
        long totalTokens = allLogs.stream()
                .mapToLong(l -> (l.getPromptTokens() == null ? 0 : l.getPromptTokens())
                        + (l.getCompletionTokens() == null ? 0 : l.getCompletionTokens()))
                .sum();

        long docCount = documentMapper.selectCount(null);
        long chunkCount = chunkMapper.selectCount(null);
        long openTickets = ticketMapper.selectCount(
                new LambdaQueryWrapper<SupportTicket>().in(SupportTicket::getStatus, List.of("OPEN", "IN_PROGRESS"))
        );
        List<ChatFeedback> badCases = feedbackMapper.selectList(
                new LambdaQueryWrapper<ChatFeedback>()
                        .eq(ChatFeedback::getRating, -1)
                        .orderByDesc(ChatFeedback::getId)
                        .last("LIMIT 10")
        );
        long badCaseCount = feedbackMapper.selectCount(
                new LambdaQueryWrapper<ChatFeedback>().eq(ChatFeedback::getRating, -1)
        );

        return MetricsOverviewDto.builder()
                .totalRequests(total)
                .successRate(total == 0 ? 100.0 : Math.round(successCount * 1000.0 / total) / 10.0)
                .fallbackRate(total == 0 ? 0.0 : Math.round(fallbackCount * 1000.0 / total) / 10.0)
                .cacheHitCount(cacheHitCount)
                .cacheHitRate(total == 0 ? 0.0 : Math.round(cacheHitCount * 1000.0 / total) / 10.0)
                .badCaseCount(badCaseCount)
                .avgTtftMs(Math.round(avgTtft))
                .avgTotalLatencyMs(Math.round(avgTotal))
                .totalTokens(totalTokens)
                .documentCount(docCount)
                .chunkCount(chunkCount)
                .openTicketCount(openTickets)
                .cloudCircuitOpen(gatewayService.isCloudCircuitOpen())
                .activeLocalModel(aiProperties.getOllama().getChatModel())
                .recentLogs(allLogs.stream().limit(15).toList())
                .recentBadCases(badCases)
                .build();
    }
}
