package com.smartdesk.ai.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.dto.TicketCreateRequest;
import com.smartdesk.ai.entity.SupportTicket;
import com.smartdesk.ai.llm.LlmToolDefinition;
import com.smartdesk.ai.service.TicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class CreateTicketTool implements AgentTool {

    private static final Set<String> ALLOWED_CATEGORIES = Set.of("NETWORK", "ACCESS", "FINANCE_SYS", "IT_SUPPORT");
    private static final Set<String> ALLOWED_PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");

    private final TicketService ticketService;
    private final ObjectMapper objectMapper;

    @Override
    public String name() {
        return "create_ticket";
    }

    @Override
    public LlmToolDefinition definition() {
        return LlmToolDefinition.builder()
                .name(name())
                .description("为用户创建一条新的企业 IT/报障/权限申请工单并自动派单。当用户明确要求提工单、报修、申请权限时调用。")
                .parametersSchema(Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "title", Map.of("type", "string", "description", "简洁明了的工单标题"),
                                "description", Map.of("type", "string", "description", "详细的问题描述或申请说明"),
                                "category", Map.of("type", "string", "description", "分类：NETWORK/ACCESS/FINANCE_SYS/IT_SUPPORT"),
                                "priority", Map.of("type", "string", "description", "优先级：LOW/MEDIUM/HIGH/URGENT")
                        ),
                        "required", List.of("title", "description")
                ))
                .build();
    }

    @Override
    public String execute(Map<String, Object> arguments, String userId) {
        try {
            TicketCreateRequest req = new TicketCreateRequest();
            req.setUserId(userId);
            String title = String.valueOf(arguments.getOrDefault("title", "AI 助手自动创建工单")).trim();
            String desc = String.valueOf(arguments.getOrDefault("description", "用户通过对话发起工单")).trim();
            String category = String.valueOf(arguments.getOrDefault("category", "IT_SUPPORT")).trim().toUpperCase();
            String priority = String.valueOf(arguments.getOrDefault("priority", "MEDIUM")).trim().toUpperCase();

            req.setTitle(title.length() > 100 ? title.substring(0, 100) : title);
            req.setDescription(desc.length() > 1000 ? desc.substring(0, 1000) : desc);
            req.setCategory(ALLOWED_CATEGORIES.contains(category) ? category : "IT_SUPPORT");
            req.setPriority(ALLOWED_PRIORITIES.contains(priority) ? priority : "MEDIUM");

            SupportTicket created = ticketService.createTicket(req);
            return "工单创建成功：" + objectMapper.writeValueAsString(created);
        } catch (Exception e) {
            return "创建工单失败: " + e.getMessage();
        }
    }
}
