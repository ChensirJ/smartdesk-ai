package com.smartdesk.ai.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmResponse {
    private String content;
    private List<LlmMessage.ToolCall> toolCalls;
    private String provider;
    private String model;
    private int promptTokens;
    private int completionTokens;
}
