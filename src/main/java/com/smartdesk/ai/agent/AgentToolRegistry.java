package com.smartdesk.ai.agent;

import com.smartdesk.ai.llm.LlmToolDefinition;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class AgentToolRegistry {

    private final Map<String, AgentTool> toolMap;

    public AgentToolRegistry(List<AgentTool> tools) {
        this.toolMap = tools.stream().collect(Collectors.toMap(AgentTool::name, Function.identity()));
    }

    public List<LlmToolDefinition> getDefinitions() {
        return toolMap.values().stream().map(AgentTool::definition).toList();
    }

    public AgentTool getTool(String name) {
        return toolMap.get(name);
    }
}
