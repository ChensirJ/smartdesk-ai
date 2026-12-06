package com.smartdesk.ai;

import com.smartdesk.ai.config.AiProperties;
import com.smartdesk.ai.service.RateLimitService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RateLimitServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private AiProperties aiProperties;
    private RateLimitService rateLimitService;

    @BeforeEach
    void setUp() {
        aiProperties = new AiProperties();
        aiProperties.getRateLimit().setQpsPerUser(5);
        aiProperties.getRateLimit().setDailyTokenLimit(1000);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        rateLimitService = new RateLimitService(redisTemplate, aiProperties);
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldAllowRequestWhenWithinQpsAndTokenQuota() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(1L);
        when(valueOperations.get(anyString())).thenReturn("200");

        assertDoesNotThrow(() -> rateLimitService.checkAndAcquire("u1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRejectWhenQpsLimitExceeded() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(0L);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> rateLimitService.checkAndAcquire("u1")
        );
        assertTrue(ex.getMessage().contains("QPS 限流"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRejectWhenDailyTokenQuotaExhausted() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any())).thenReturn(1L);
        when(valueOperations.get(anyString())).thenReturn("1000");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> rateLimitService.checkAndAcquire("u1")
        );
        assertTrue(ex.getMessage().contains("Token 额度"));
    }

    @Test
    void shouldIncrementDailyTokensAndSetTtl() {
        rateLimitService.recordTokenUsage("u1", 256);

        verify(valueOperations).increment(contains("u1"), eq(256L));
        verify(redisTemplate).expire(contains("u1"), any(Duration.class));
    }
}
