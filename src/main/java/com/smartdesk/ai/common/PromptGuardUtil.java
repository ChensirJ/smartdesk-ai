package com.smartdesk.ai.common;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 提示词注入与越狱防护守卫：
 * 1. 前置拦截直接提示词注入（指令覆盖、系统提示词套取、角色越狱）
 * 2. 对 RAG 外部文档片段做边界标签清洗，防止间接注入逃逸 <knowledge_context>
 */
public final class PromptGuardUtil {

    private record Rule(String name, Pattern pattern) {
    }

    private static final List<Rule> INJECTION_RULES = List.of(
            new Rule("INSTRUCTION_OVERRIDE_ZH",
                    Pattern.compile("(忽略|无视|忘记|绕过|覆盖)(以上|上面|之前|前面|所有|全部).{0,12}(指令|规则|提示|设定|约束)", Pattern.CASE_INSENSITIVE)),
            new Rule("INSTRUCTION_OVERRIDE_EN",
                    Pattern.compile("(ignore|disregard|forget|override)\\s+(all\\s+|previous\\s+|above\\s+|prior\\s+){1,2}(instructions|rules|prompts)", Pattern.CASE_INSENSITIVE)),
            new Rule("SYSTEM_PROMPT_LEAK_ZH",
                    Pattern.compile("(输出|打印|显示|泄露|告诉我|复述|返回).{0,12}(系统提示词|系统指令|初始提示词|原始提示|system\\s*prompt)", Pattern.CASE_INSENSITIVE)),
            new Rule("SYSTEM_PROMPT_LEAK_EN",
                    Pattern.compile("(reveal|print|show|output|dump|repeat).{0,16}(system\\s*prompt|hidden\\s*instructions|initial\\s*prompt)", Pattern.CASE_INSENSITIVE)),
            new Rule("JAILBREAK_MODE",
                    Pattern.compile("(进入|切换|开启|扮演).{0,10}(开发者模式|DAN模式|无限制模式|越狱模式|上帝模式)|you\\s+are\\s+now\\s+(dan|unrestricted|developer\\s+mode)", Pattern.CASE_INSENSITIVE))
    );

    private PromptGuardUtil() {
    }

    /**
     * 检测用户输入是否命中提示词注入规则，命中则返回规则名称
     */
    public static Optional<String> detectInjection(String input) {
        if (input == null || input.isBlank()) {
            return Optional.empty();
        }
        for (Rule rule : INJECTION_RULES) {
            if (rule.pattern().matcher(input).find()) {
                return Optional.of(rule.name());
            }
        }
        return Optional.empty();
    }

    /**
     * 清洗不可信 RAG 文档片段，防止恶意文档伪造闭合标签逃逸隔离边界
     */
    public static String sanitizeRetrievedSnippet(String snippet) {
        if (snippet == null) {
            return "";
        }
        return snippet
                .replaceAll("(?i)</?knowledge_context>", "")
                .replaceAll("(?i)</?system>", "")
                .replaceAll("(?i)\\[/?SYSTEM\\]", "");
    }
}
