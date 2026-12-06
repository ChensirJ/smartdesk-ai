package com.smartdesk.ai.rag;

import com.smartdesk.ai.llm.LlmMessage;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 多轮对话 Query Rewrite（查询改写服务）：
 * 当用户在多轮对话中使用指代词或省略主语（如“那二线城市呢？”、“这个怎么申请？”），
 * 自动结合上一轮用户问题补全核心主题词，显著提升 RAG 混合检索的多轮召回率。
 */
@Service
public class QueryRewriteService {

    private static final Pattern FOLLOW_UP_PATTERN = Pattern.compile(
            "^(那|那么|还有|另外|它|这个|那个|这些|上述|上面|二线|三线|如果|怎么|如何|呢|吗)"
                    + "|(呢[？?]?$|怎么样[？?]?$|多少钱[？?]?$|怎么处理[？?]?$)"
    );

    public String rewrite(String currentQuery, List<LlmMessage> history) {
        if (currentQuery == null || currentQuery.isBlank() || history == null || history.isEmpty()) {
            return currentQuery;
        }
        String trimmed = currentQuery.trim();
        if (!needsRewrite(trimmed)) {
            return trimmed;
        }

        // 查找最近一条包含核心主题的用户历史问题
        String lastUserTopic = null;
        for (int i = history.size() - 1; i >= 0; i--) {
            LlmMessage m = history.get(i);
            if ("user".equals(m.getRole()) && m.getContent() != null && m.getContent().trim().length() >= 4) {
                lastUserTopic = m.getContent().trim();
                break;
            }
        }
        if (lastUserTopic == null || trimmed.contains(lastUserTopic)) {
            return trimmed;
        }
        // 提取上一轮核心上下文（控制长度避免稀释检索权重）
        String topicPrefix = lastUserTopic.length() > 32 ? lastUserTopic.substring(0, 32) : lastUserTopic;
        return topicPrefix + " " + trimmed;
    }

    public boolean needsRewrite(String query) {
        if (query == null || query.isBlank()) {
            return false;
        }
        return query.length() <= 16 || FOLLOW_UP_PATTERN.matcher(query).find();
    }
}
