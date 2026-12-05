package com.smartdesk.ai.common;

import java.util.regex.Pattern;

/**
 * AI 请求前置数据脱敏工具（手机号、身份证号、邮箱、银行卡号）
 * 保障敏感信息不外泄至第三方云端大模型或审计日志
 */
public final class DesensitizeUtil {

    private static final Pattern PHONE_PATTERN = Pattern.compile("(?<!\\d)(1[3-9]\\d)(\\d{4})(\\d{4})(?!\\d)");
    private static final Pattern ID_CARD_PATTERN = Pattern.compile("(?<!\\d)([1-9]\\d{5})(\\d{8})(\\d{3}[\\dXx])(?!\\d)");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("([a-zA-Z0-9._%+-]{2})[a-zA-Z0-9._%+-]*(@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,})");
    private static final Pattern BANK_CARD_PATTERN = Pattern.compile("(?<!\\d)(\\d{4})\\d{8,11}(\\d{4})(?!\\d)");

    private DesensitizeUtil() {
    }

    public static String mask(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        String result = PHONE_PATTERN.matcher(input).replaceAll("$1****$3");
        result = ID_CARD_PATTERN.matcher(result).replaceAll("$1********$3");
        result = EMAIL_PATTERN.matcher(result).replaceAll("$1***$2");
        result = BANK_CARD_PATTERN.matcher(result).replaceAll("$1********$2");
        return result;
    }

    /**
     * 判断文本是否包含敏感隐私关键词，触发本地 Ollama 隐私路由
     */
    public static boolean containsSensitiveKeywords(String input) {
        if (input == null) {
            return false;
        }
        String lower = input.toLowerCase();
        return lower.contains("薪资") || lower.contains("薪酬") || lower.contains("密码")
                || lower.contains("机密") || lower.contains("内部财务") || lower.contains("身份证");
    }
}
