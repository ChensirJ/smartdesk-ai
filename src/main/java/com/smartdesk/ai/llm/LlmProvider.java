package com.smartdesk.ai.llm;

import java.util.List;
import java.util.function.Consumer;

/**
 * 统一大模型策略接口：屏蔽 Ollama / 通义千问 / DeepSeek / OpenAI 底层协议差异
 */
public interface LlmProvider {

    String providerName();

    String modelName();

    boolean isAvailable();

    /**
     * 同步调用（支持 Function Calling 工具调用）
     */
    LlmResponse chat(List<LlmMessage> messages, List<LlmToolDefinition> tools);

    /**
     * 流式调用（逐 Token 回调，返回聚合结果与耗时统计）
     */
    LlmResponse streamChat(List<LlmMessage> messages, Consumer<String> onToken);
}
