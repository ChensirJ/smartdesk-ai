package com.smartdesk.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.entity.ChatMessage;
import com.smartdesk.ai.entity.ChatSession;
import com.smartdesk.ai.llm.LlmMessage;
import com.smartdesk.ai.mapper.ChatMessageMapper;
import com.smartdesk.ai.mapper.ChatSessionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 会话上下文记忆服务：
 * - Redis 缓存最近 8 条热对话（滑动窗口，控制 4B 模型上下文长度）
 * - MySQL 持久化完整会话记录与引用/工具轨迹
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatMemoryService {

    private static final int MAX_WINDOW_MESSAGES = 8;
    private static final int SUMMARY_TRIGGER_COUNT = 10;
    private static final Duration CACHE_TTL = Duration.ofHours(6);

    private final StringRedisTemplate redisTemplate;
    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ObjectMapper objectMapper;

    public String ensureSession(String sessionId, String userId, String firstMessage, String mode) {
        if (sessionId != null && !sessionId.isBlank()) {
            ChatSession existing = sessionMapper.selectOne(
                    new LambdaQueryWrapper<ChatSession>().eq(ChatSession::getSessionId, sessionId)
            );
            if (existing != null) {
                return sessionId;
            }
        }
        String newId = (sessionId != null && !sessionId.isBlank())
                ? sessionId
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String title = firstMessage.length() > 28 ? firstMessage.substring(0, 28) + "..." : firstMessage;
        sessionMapper.insert(ChatSession.builder()
                .sessionId(newId)
                .userId(userId == null ? "demo-user" : userId)
                .title(title)
                .mode(mode == null ? "AUTO" : mode)
                .build());
        return newId;
    }

    public List<LlmMessage> getRecentHistory(String sessionId) {
        String key = redisKey(sessionId);
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (cached != null) {
                return objectMapper.readValue(cached, new TypeReference<>() {});
            }
        } catch (Exception e) {
            log.warn("读取 Redis 会话缓存失败，降级查询 MySQL: {}", e.getMessage());
        }

        List<ChatMessage> dbMessages = messageMapper.selectList(
                new LambdaQueryWrapper<ChatMessage>()
                        .eq(ChatMessage::getSessionId, sessionId)
                        .orderByDesc(ChatMessage::getId)
                        .last("LIMIT " + MAX_WINDOW_MESSAGES)
        );
        List<LlmMessage> result = new ArrayList<>();
        for (int i = dbMessages.size() - 1; i >= 0; i--) {
            ChatMessage m = dbMessages.get(i);
            result.add(LlmMessage.builder().role(m.getRole()).content(m.getContent()).build());
        }
        saveToCache(sessionId, result);
        return result;
    }

    public void appendMessage(String sessionId, String role, String content,
                              String citationsJson, String toolCallsJson,
                              String modelUsed, String traceId) {
        messageMapper.insert(ChatMessage.builder()
                .sessionId(sessionId)
                .role(role)
                .content(content)
                .citationsJson(citationsJson)
                .toolCallsJson(toolCallsJson)
                .modelUsed(modelUsed)
                .traceId(traceId)
                .build());

        List<LlmMessage> history = new ArrayList<>(getRecentHistory(sessionId));
        history.add(LlmMessage.builder().role(role).content(content).build());
        while (history.size() > MAX_WINDOW_MESSAGES) {
            history.remove(0);
        }
        saveToCache(sessionId, history);
        compressSummaryIfNeeded(sessionId);
    }

    public String getSessionSummary(String sessionId) {
        ChatSession session = sessionMapper.selectOne(
                new LambdaQueryWrapper<ChatSession>().eq(ChatSession::getSessionId, sessionId)
        );
        return session != null ? session.getSummary() : null;
    }

    /**
     * 长会话自动摘要压缩：当会话消息超过滑动窗口阈值时，将早期对话提炼为滚动摘要并写入 chat_session.summary，
     * 避免 4B 本地模型上下文超长同时保留早期关键信息
     */
    public void compressSummaryIfNeeded(String sessionId) {
        try {
            Long totalCount = messageMapper.selectCount(
                    new LambdaQueryWrapper<ChatMessage>().eq(ChatMessage::getSessionId, sessionId)
            );
            if (totalCount == null || totalCount < SUMMARY_TRIGGER_COUNT) {
                return;
            }
            List<ChatMessage> all = getSessionMessages(sessionId);
            int overflow = all.size() - MAX_WINDOW_MESSAGES;
            if (overflow <= 0) {
                return;
            }
            StringBuilder summary = new StringBuilder();
            for (int i = 0; i < overflow; i++) {
                ChatMessage m = all.get(i);
                String roleLabel = "user".equals(m.getRole()) ? "用户" : "助手";
                String text = m.getContent() == null ? "" : m.getContent().replaceAll("\\s+", " ").trim();
                if (text.length() > 60) {
                    text = text.substring(0, 60) + "...";
                }
                summary.append(roleLabel).append(": ").append(text).append("；");
                if (summary.length() > 420) {
                    break;
                }
            }
            ChatSession session = sessionMapper.selectOne(
                    new LambdaQueryWrapper<ChatSession>().eq(ChatSession::getSessionId, sessionId)
            );
            if (session != null) {
                session.setSummary(summary.toString());
                sessionMapper.updateById(session);
            }
        } catch (Exception e) {
            log.debug("长会话摘要压缩跳过: {}", e.getMessage());
        }
    }

    public List<ChatSession> listSessions(String userId) {
        return sessionMapper.selectList(
                new LambdaQueryWrapper<ChatSession>()
                        .eq(ChatSession::getUserId, userId == null ? "demo-user" : userId)
                        .orderByDesc(ChatSession::getUpdatedAt)
                        .last("LIMIT 30")
        );
    }

    public List<ChatMessage> getSessionMessages(String sessionId) {
        return messageMapper.selectList(
                new LambdaQueryWrapper<ChatMessage>()
                        .eq(ChatMessage::getSessionId, sessionId)
                        .orderByAsc(ChatMessage::getId)
        );
    }

    private void saveToCache(String sessionId, List<LlmMessage> messages) {
        try {
            redisTemplate.opsForValue().set(redisKey(sessionId), objectMapper.writeValueAsString(messages), CACHE_TTL);
        } catch (Exception e) {
            log.warn("写入 Redis 会话缓存失败: {}", e.getMessage());
        }
    }

    private String redisKey(String sessionId) {
        return "ai:memory:session:" + sessionId;
    }
}
