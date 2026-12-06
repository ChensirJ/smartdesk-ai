package com.smartdesk.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.dto.CitationDto;
import com.smartdesk.ai.security.JwtTokenUtil;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 热点问答 Redis 缓存服务：
 * 针对企业高频重复问答（如发票抬头、报销标准、VPN 配置），命中后毫秒级直接返回，实现 0 Token 消耗与低延迟响应
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemanticCacheService {

    private final StringRedisTemplate redisTemplate;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CachedAnswer {
        private String answer;
        private String model;
        private List<CitationDto> citations;
    }

    public Optional<CachedAnswer> get(String department, String mode, String normalizedQuery) {
        if (!aiProperties.getCache().isEnabled() || normalizedQuery == null || normalizedQuery.isBlank()) {
            return Optional.empty();
        }
        try {
            String raw = redisTemplate.opsForValue().get(cacheKey(department, mode, normalizedQuery));
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, CachedAnswer.class));
        } catch (Exception e) {
            log.debug("读取问答缓存失败: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void put(String department, String mode, String normalizedQuery, CachedAnswer value) {
        if (!aiProperties.getCache().isEnabled() || normalizedQuery == null || normalizedQuery.isBlank() || value == null) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(value);
            Duration ttl = Duration.ofMinutes(aiProperties.getCache().getTtlMinutes());
            redisTemplate.opsForValue().set(cacheKey(department, mode, normalizedQuery), json, ttl);
        } catch (Exception e) {
            log.debug("写入问答缓存失败: {}", e.getMessage());
        }
    }

    public String normalizeQuery(String query) {
        if (query == null) {
            return "";
        }
        return query.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[？?！!。.,，\\s]+", "");
    }

    private String cacheKey(String department, String mode, String query) {
        String dept = (department == null || department.isBlank()) ? "ALL" : department;
        String m = (mode == null || mode.isBlank()) ? "AUTO" : mode.toUpperCase(Locale.ROOT);
        String hash = JwtTokenUtil.sha256Hex(normalizeQuery(query)).substring(0, 24);
        return "ai:qa:cache:" + dept + ":" + m + ":" + hash;
    }
}
