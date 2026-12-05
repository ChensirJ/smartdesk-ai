package com.smartdesk.ai.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.entity.SupportTicket;
import com.smartdesk.ai.llm.LlmToolDefinition;
import com.smartdesk.ai.service.TicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class QueryTicketTool implements AgentTool {

    private final TicketService ticketService;
    private final ObjectMapper objectMapper;

    @Override
    public String name() {
        return "query_ticket";
    }

    @Override
    public LlmToolDefinition definition() {
        return LlmToolDefinition.builder()
                .name(name())
                .description("查询企业 IT/客服工单详情或当前工单列表。当用户询问工单状态、工单进度或给出 TK- 开头的工单号时调用。")
                .parametersSchema(Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "ticketNo", Map.of("type", "string", "description", "可选，工单编号，例如 TK-20260001；不传则返回最近工单列表"),
                                "status", Map.of("type", "string", "description", "可选，按状态筛选：OPEN/IN_PROGRESS/RESOLVED/CLOSED")
                        )
                ))
                .build();
    }

    @Override
    public String execute(Map<String, Object> arguments, String userId) {
        try {
            String ticketNo = arguments == null ? null : (String) arguments.get("ticketNo");
            if (ticketNo != null && !ticketNo.isBlank()) {
                SupportTicket t = ticketService.findByTicketNo(ticketNo);
                if (t == null) {
                    return "未找到工单号 " + ticketNo + "，请核对编号是否正确。";
                }
                return objectMapper.writeValueAsString(t);
            }
            String status = arguments == null ? null : (String) arguments.get("status");
            List<SupportTicket> list = ticketService.listTickets(status);
            return objectMapper.writeValueAsString(list.stream().limit(5).toList());
        } catch (Exception e) {
            return "查询工单失败: " + e.getMessage();
        }
    }
}
