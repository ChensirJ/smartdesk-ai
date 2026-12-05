package com.smartdesk.ai.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class TicketCreateRequest {
    private String userId = "demo-user";

    @NotBlank(message = "工单标题不能为空")
    private String title;

    @NotBlank(message = "问题描述不能为空")
    private String description;

    private String category = "IT_SUPPORT";
    private String priority = "MEDIUM";
}
