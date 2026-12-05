package com.smartdesk.ai.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmToolDefinition {
    private String name;
    private String description;
    private Map<String, Object> parametersSchema;
}
