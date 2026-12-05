package com.smartdesk.ai.service;

import com.smartdesk.ai.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Collections;

/**
 * 双维度 AI 限流服务：
 * 1. 基于 Redis + Lua 脚本的原子 QPS 限流
 * 2. 基于 Redis 计数器的每日 Token 额度管控
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitService {

    private final StringRedisTemplate redisTemplate;
    private final AiProperties aiProperties;

    private static final DefaultRedisScript<Long> QPS_SCRIPT;

    static {
        QPS_SCRIPT = new DefaultRedisScript<>();
        QPS_SCRIPT.setLocation(new ClassPathResource("lua/rate_limit.lua"));
        QPS_SCRIPT.setResultType(Long.class);
    }

    public void checkAndAcquire(String userId) {
        String uid = (userId == null || userId.isBlank()) ? "demo-user" : userId;
        // 1. QPS 原子限流
        String qpsKey = "ai:ratelimit:qps:" + uid;
        Long allowed = redisTemplate.execute(
                QPS_SCRIPT,
                Collections.singletonList(qpsKey),
                "1",
                String.valueOf(aiProperties.getRateLimit().getQpsPerUser())
        );
        if (allowed == null || allowed == 0L) {
            throw new IllegalStateException("请求过于频繁，已触发 AI 网关 QPS 限流保护，请稍后再试");
        }

        // 2. 每日 Token 额度检查
        String tokenKey = dailyTokenKey(uid);
        String usedStr = redisTemplate.opsForValue().get(tokenKey);
        long used = usedStr == null ? 0L : Long.parseLong(usedStr);
        if (used >= aiProperties.getRateLimit().getDailyTokenLimit()) {
            throw new IllegalStateException("今日 Token 额度已耗尽 (" + used + "/" + aiProperties.getRateLimit().getDailyTokenLimit() + ")");
        }
    }

    public void recordTokenUsage(String userId, int totalTokens) {
        if (totalTokens <= 0) {
            return;
        }
        String uid = (userId == null || userId.isBlank()) ? "demo-user" : userId;
        String key = dailyTokenKey(uid);
        redisTemplate.opsForValue().increment(key, totalTokens);
        redisTemplate.expire(key, Duration.ofHours(26));
    }

    private String dailyTokenKey(String uid) {
        return "ai:quota:tokens:" + LocalDate.now() + ":" + uid;
    }
}
