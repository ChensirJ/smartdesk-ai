package com.smartdesk.ai.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ChatRequest {
    private String sessionId;
    private String userId = "demo-user";

    @NotBlank(message = "消息内容不能为空")
    private String message;

    /**
     * AUTO（智能编排：Agent + RAG）| RAG（强制知识库）| AGENT（强制工具编排）| DIRECT（纯对话）
     */
    private String mode = "AUTO";

    /**
     * AUTO | LOCAL | CLOUD
     */
    private String routePreference = "AUTO";
}
