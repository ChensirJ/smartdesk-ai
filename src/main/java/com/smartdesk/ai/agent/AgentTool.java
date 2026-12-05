package com.smartdesk.ai.agent;

import com.smartdesk.ai.llm.LlmToolDefinition;

import java.util.Map;

/**
 * Agent Function Calling 工具统一接口
 */
public interface AgentTool {

    String name();

    LlmToolDefinition definition();

    String execute(Map<String, Object> arguments, String userId);
}
