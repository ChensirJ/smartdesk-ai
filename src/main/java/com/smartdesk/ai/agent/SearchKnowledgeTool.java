package com.smartdesk.ai.agent;

import com.smartdesk.ai.dto.CitationDto;
import com.smartdesk.ai.llm.LlmToolDefinition;
import com.smartdesk.ai.rag.RagService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class SearchKnowledgeTool implements AgentTool {

    private final RagService ragService;

    @Override
    public String name() {
        return "search_knowledge_base";
    }

    @Override
    public LlmToolDefinition definition() {
        return LlmToolDefinition.builder()
                .name(name())
                .description("检索企业内部 RAG 知识库文档（如规章制度、IT 手册、报销流程、研发规范等）。")
                .parametersSchema(Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "query", Map.of("type", "string", "description", "用于检索知识库的关键词或问题")
                        ),
                        "required", List.of("query")
                ))
                .build();
    }

    @Override
    public String execute(Map<String, Object> arguments, String userId) {
        String query = arguments == null ? "" : String.valueOf(arguments.getOrDefault("query", ""));
        List<CitationDto> citations = ragService.hybridSearch(query, 4);
        if (citations.isEmpty()) {
            return "知识库中未检索到与「" + query + "」相关的文档片段。";
        }
        return ragService.buildRagContextPrompt(citations);
    }
}
